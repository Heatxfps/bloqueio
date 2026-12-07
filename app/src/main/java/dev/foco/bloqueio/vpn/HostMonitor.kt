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
    FAILOVER("Servidor fora — sem VPN"),
    PROBING("Testando retorno"),
}

/**
 * Trava o Tailscale ligado (ForceEnabled + Always-on) e faz failover quando o servidor cai.
 * Não precisa de configuração: "servidor caiu" = rede física validada pelo Android, mas
 * nenhuma internet passando pela VPN (inclusive DNS). Ver docs/funcionalidades/01-vpn.md.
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
                policy.setTailscaleForceEnabled(false, pkg)
                policy.setAlwaysOnVpn(null, false)
                set(VpnState.DISABLED)
                return
            }
            !tailscale.isInstalled(pkg) -> return set(VpnState.NOT_INSTALLED)
            !policy.isDeviceOwner -> return set(VpnState.NO_OWNER)
        }

        if (_state.value == VpnState.FAILOVER) {
            tryRecover(cfg, screenOn)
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
            if (fails >= cfg.failThreshold) enterFailover(pkg) else set(VpnState.CONNECTING)
        }
    }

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
        val now = System.currentTimeMillis()
        if (cfg.probeOnlyScreenOff && screenOn) return
        if (now - lastProbeAt < cfg.retryMinutes * 60_000L) return
        lastProbeAt = now
        if (!tailscale.isUnderlyingNetworkValidated()) return
        set(VpnState.PROBING)
        policy.setAlwaysOnVpn(pkg, lockdown = false)
        val started = System.currentTimeMillis()
        // Até 15 s para o Tailscale subir; depois tenta pela rede da VPN até o prazo.
        while (!tailscale.isVpnActive() && System.currentTimeMillis() - started < 15_000) delay(500)
        val window = if (screenOn) 10_000L else 20_000L
        val ok = tailscale.isVpnActive() && quickProbe(window)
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
