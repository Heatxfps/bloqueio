package dev.foco.bloqueio.vpn

import android.util.Log
import dev.foco.bloqueio.admin.PolicyManager
import dev.foco.bloqueio.data.VpnConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.net.Network
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

enum class VpnState(val label: String) {
    DISABLED("Desativada"),
    NO_OWNER("Sem proteção do sistema"),
    NOT_INSTALLED("Tailscale não instalado"),
    CONNECTING("Conectando"),
    PROTECTED("Protegida"),
    OFFLINE("Sem internet"),
    BACKUP_DNS("Ligada — DNS de reserva"),
    FAILOVER("Servidor fora — sem VPN"),
    PROBING("Testando retorno"),
}

/**
 * Trava o Tailscale ligado (ForceEnabled + Always-on) e faz failover quando o servidor cai.
 * Não precisa de configuração: "servidor caiu" = rede física validada pelo Android, mas
 * nenhuma internet passando pela VPN (inclusive DNS). Ver docs/funcionalidades/01-vpn.md.
 *
 * Queda em dois passos: primeiro troca só o DNS do servidor pelo da Cloudflare com filtro e
 * mantém a VPN ([VpnState.BACKUP_DNS]); se nem assim houver internet (o servidor também é o
 * exit node), desliga a VPN e deixa o filtro ligado ([VpnState.FAILOVER]).
 *
 * Ligar/desligar é sempre feito pelo Always-on (Device Owner), nunca pelos intents do
 * Tailscale: tirar o Always-on revoga a permissão de VPN, e a janela para concedê-la de
 * novo é bloqueada por DISALLOW_CONFIG_VPN. Repor o Always-on concede a permissão.
 */
class HostMonitor(
    private val policy: PolicyManager,
    private val tailscale: TailscaleController,
) {
    private val _state = MutableStateFlow(VpnState.CONNECTING)
    val state: StateFlow<VpnState> = _state.asStateFlow()

    private var fails = 0
    private var lastProbeAt = 0L
    private var filterFails = 0
    private var filterRetryAt = 0L
    private val mutex = Mutex()

    /**
     * Uma verificação. [screenOn] decide se o teste de volta do servidor pode rodar agora
     * (ver [VpnConfig.probeOnlyScreenOff]). Chamadas simultâneas (ciclo de 30 s e tela apagando)
     * são enfileiradas.
     */
    suspend fun tick(cfg: VpnConfig, screenOn: Boolean = true) = mutex.withLock { tickLocked(cfg, screenOn) }

    private suspend fun tickLocked(cfg: VpnConfig, screenOn: Boolean) {
        val pkg = cfg.tailscalePackage
        when {
            !cfg.enabled -> {
                endBackupDns(pkg)
                policy.setTailscaleForceEnabled(false, pkg)
                policy.setAlwaysOnVpn(null, false)
                set(VpnState.DISABLED)
                return
            }
            !tailscale.isInstalled(pkg) -> {
                endBackupDns(pkg)
                return set(VpnState.NOT_INSTALLED)
            }
            !policy.isDeviceOwner -> return set(VpnState.NO_OWNER)
        }

        // Opção desligada no Admin: devolve o DNS normal.
        if (!cfg.backupDns && policy.isBackupDnsActive) {
            endBackupDns(pkg)
            if (_state.value == VpnState.BACKUP_DNS) set(VpnState.CONNECTING)
        }

        if (_state.value == VpnState.FAILOVER) {
            keepFilter(cfg)
            tryRecover(cfg, screenOn)
            return
        }

        // Também cobre o serviço reiniciado no meio da queda: sem isto, a internet funcionando
        // pelo DNS de reserva passaria por "Protegida" e o DNS do servidor nunca voltaria.
        if (policy.isBackupDnsActive) {
            backupTick(cfg, screenOn)
            return
        }

        lockOn(pkg)
        val vpnUp = tailscale.isVpnActive()

        if (!tailscale.isUnderlyingNetworkValidated()) {
            // Sem sinal/Wi‑Fi: não é culpa do servidor, não desconecta.
            fails = 0
            set(VpnState.OFFLINE)
            return
        }

        if (vpnUp && internetProbe()) {
            fails = 0
            set(VpnState.PROTECTED)
        } else {
            fails++
            Log.w(TAG, "Sem internet pela VPN (vpnUp=$vpnUp) falha $fails/${cfg.failThreshold}")
            when {
                fails < cfg.failThreshold -> set(VpnState.CONNECTING)
                cfg.backupDns -> enterBackupDns(cfg)
                else -> enterFailover(pkg)
            }
        }
    }

    /** 1º passo da queda: a VPN continua, só o DNS sai do servidor e vai para a Cloudflare. */
    private suspend fun enterBackupDns(cfg: VpnConfig) {
        val pkg = cfg.tailscalePackage
        Log.w(TAG, "Servidor fora: trocando o DNS pelo da Cloudflare com filtro")
        fails = 0
        filterFails = 0
        filterRetryAt = 0
        lastProbeAt = System.currentTimeMillis()
        if (switchToBackupDns(pkg)) {
            set(VpnState.BACKUP_DNS)
        } else {
            Log.w(TAG, "Sem internet mesmo com outro DNS: o servidor também é a saída da VPN")
            enterFailover(pkg)
            keepFilter(cfg) // com a VPN desligada, o DNS da Cloudflare fica acessível
        }
    }

    /** Troca o DNS e diz se a internet passa pela VPN com ele. */
    private suspend fun switchToBackupDns(pkg: String): Boolean {
        policy.beginBackupDns(pkg)
        delay(3_000) // o Tailscale refaz a interface ao receber a política
        val filtered = enableFilter()
        val ok = quickProbe(10_000)
        Log.i(TAG, "DNS de reserva: filtro=$filtered internet=$ok")
        return ok
    }

    /** VPN ligada com o DNS de reserva: confere a internet e, na hora certa, testa o servidor. */
    private suspend fun backupTick(cfg: VpnConfig, screenOn: Boolean) {
        val pkg = cfg.tailscalePackage
        lockOn(pkg)
        policy.beginBackupDns(pkg)
        keepFilter(cfg)
        if (!tailscale.isUnderlyingNetworkValidated()) {
            fails = 0
            set(VpnState.OFFLINE)
            return
        }
        if (!(tailscale.isVpnActive() && internetProbe())) {
            fails++
            Log.w(TAG, "Sem internet com o DNS de reserva, falha $fails/${cfg.failThreshold}")
            if (fails >= cfg.failThreshold) enterFailover(pkg)
            return
        }
        fails = 0
        set(VpnState.BACKUP_DNS)
        if (!probeDue(cfg, screenOn)) return
        lastProbeAt = System.currentTimeMillis()
        set(VpnState.PROBING)
        endBackupDns(pkg)
        delay(3_000)
        if (serverAnswers(if (screenOn) 10_000L else 20_000L)) {
            Log.i(TAG, "Servidor voltou: DNS dele de novo")
            set(VpnState.PROTECTED)
        } else {
            Log.i(TAG, "Servidor ainda fora: de volta ao DNS de reserva")
            switchToBackupDns(pkg) // se falhar, os próximos ciclos contam e desligam a VPN
            set(VpnState.BACKUP_DNS)
        }
    }

    /**
     * Mantém o filtro durante a queda. Rede que bloqueia DNS criptografado (porta 853) deixaria o
     * celular sem internet: nesse caso o filtro é solto e tentado de novo depois.
     */
    private suspend fun keepFilter(cfg: VpnConfig) {
        if (!cfg.backupDns) return
        policy.beginBackupDns(cfg.tailscalePackage)
        val now = System.currentTimeMillis()
        val validated = tailscale.isUnderlyingNetworkValidated()
        if (!policy.isFilterDnsOn) {
            filterFails = 0
            if (validated && now >= filterRetryAt && !enableFilter()) {
                Log.w(TAG, "Esta rede não alcança o DNS da Cloudflare; sem filtro por enquanto")
                filterRetryAt = now + cfg.retryMinutes * 60_000L
            }
            return
        }
        if (validated || !tailscale.hasUnderlyingNetwork()) {
            filterFails = 0
        } else if (++filterFails >= cfg.failThreshold) {
            Log.w(TAG, "Rede sem internet com o filtro ligado: soltando o filtro")
            withContext(Dispatchers.IO) { policy.disableFilterDns() }
            filterFails = 0
            filterRetryAt = now + cfg.retryMinutes * 60_000L
        }
    }

    private suspend fun enableFilter() = withContext(Dispatchers.IO) { policy.enableFilterDns() }

    private suspend fun endBackupDns(pkg: String) = withContext(Dispatchers.IO) { policy.endBackupDns(pkg) }

    private fun probeDue(cfg: VpnConfig, screenOn: Boolean) =
        !(cfg.probeOnlyScreenOff && screenOn) &&
            System.currentTimeMillis() - lastProbeAt >= cfg.retryMinutes * 60_000L

    private fun enterFailover(pkg: String) {
        Log.w(TAG, "Failover: servidor fora, desligando o Tailscale")
        policy.setTailscaleForceEnabled(false, pkg)
        policy.setAlwaysOnVpn(null, false) // derruba a VPN
        tailscale.disconnect(pkg)
        fails = 0
        lastProbeAt = System.currentTimeMillis()
        set(VpnState.FAILOVER)
    }

    /**
     * Testa se o servidor voltou. Não existe teste "por fora": o Tailscale manda todo o tráfego
     * para o servidor, então enquanto ele está ligado com o servidor fora não passa internet.
     * Por isso o teste é curto (sai no primeiro sucesso, desiste em poucos segundos) e, por
     * padrão, só roda com a tela apagada, quando a queda não atrapalha ninguém.
     */
    private suspend fun tryRecover(cfg: VpnConfig, screenOn: Boolean) {
        val pkg = cfg.tailscalePackage
        if (!probeDue(cfg, screenOn)) return
        lastProbeAt = System.currentTimeMillis()
        if (!tailscale.isUnderlyingNetworkValidated()) return
        set(VpnState.PROBING)
        endBackupDns(pkg) // o teste é com o DNS do servidor
        policy.setAlwaysOnVpn(pkg, lockdown = false)
        val started = System.currentTimeMillis()
        // Até 15 s para o Tailscale subir; depois tenta pela rede da VPN até o prazo.
        while (!tailscale.isVpnActive() && System.currentTimeMillis() - started < 15_000) delay(500)
        val window = if (screenOn) 10_000L else 20_000L
        val ok = tailscale.isVpnActive() && serverAnswers(window)
        Log.i(TAG, "Teste de volta levou ${(System.currentTimeMillis() - started) / 1000} s (tela ${if (screenOn) "ligada" else "apagada"})")
        if (ok) {
            Log.i(TAG, "Servidor voltou: travando a VPN de novo")
            lockOn(pkg)
            fails = 0
            set(VpnState.PROTECTED)
        } else {
            Log.i(TAG, "Servidor ainda fora")
            policy.setAlwaysOnVpn(null, false)
            set(VpnState.FAILOVER)
            keepFilter(cfg)
        }
    }

    /**
     * ForceEnabled (botão desconectar desabilitado) + Always-on SEM lockdown.
     * O lockdown quebra o DNS do aparelho inteiro com o Tailscale (testado no S25 Ultra /
     * Android 17) e iria contra o failover; trocar de VPN já é impedido por DISALLOW_CONFIG_VPN.
     */
    private fun lockOn(pkg: String) {
        policy.setTailscaleForceEnabled(true, pkg)
        policy.setAlwaysOnVpn(pkg, lockdown = false)
    }

    private fun set(s: VpnState) {
        if (_state.value != s) Log.i(TAG, "Estado: ${_state.value} -> $s")
        _state.value = s
    }

    /** O DNS do servidor (sem cache) e a internet pela VPN respondem dentro do prazo? */
    private suspend fun serverAnswers(windowMs: Long): Boolean {
        val until = System.currentTimeMillis() + windowMs
        while (System.currentTimeMillis() < until) {
            if (tailscale.vpnDnsAnswers() && quickProbe(3_000)) return true
            delay(1_000)
        }
        return false
    }

    /** Tenta pela rede da VPN a cada ~1 s até dar certo ou o prazo acabar. */
    private suspend fun quickProbe(windowMs: Long): Boolean {
        val until = System.currentTimeMillis() + windowMs
        while (System.currentTimeMillis() < until) {
            val net = tailscale.vpnNetwork()
            if (PROBE_URLS.any { probe(it, net, timeoutMs = 2_500) }) return true
            delay(1_000)
        }
        return false
    }

    /** Duas tentativas, dois destinos: um soluço da rede não conta como falha. */
    private suspend fun internetProbe(): Boolean {
        repeat(2) { attempt ->
            for (url in PROBE_URLS) if (probe(url)) return true
            if (attempt == 0) delay(3_000)
        }
        return false
    }

    private suspend fun probe(url: String, network: Network? = null, timeoutMs: Int = 6_000): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val c = (network?.openConnection(URL(url)) ?: URL(url).openConnection()) as HttpURLConnection
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.instanceFollowRedirects = false
            c.useCaches = false
            try {
                c.responseCode in 200..399
            } finally {
                c.disconnect()
            }
        }.onFailure { Log.d(TAG, "Probe $url falhou: ${it.javaClass.simpleName} ${it.message}") }
            .getOrDefault(false)
    }

    private companion object {
        const val TAG = "HostMonitor"
        val PROBE_URLS = listOf(
            "https://connectivitycheck.gstatic.com/generate_204",
            "https://www.cloudflare.com/cdn-cgi/trace",
        )
    }
}
