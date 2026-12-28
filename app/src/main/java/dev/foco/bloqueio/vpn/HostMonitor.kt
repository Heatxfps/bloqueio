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
import kotlinx.coroutines.withContext

enum class VpnState(val label: String) {
    DISABLED("Desativada"),
    NO_OWNER("Sem proteção do sistema"),
    NOT_INSTALLED("Tailscale não instalado"),
    CONNECTING("Conectando"),
    PROTECTED("Protegida"),
    OFFLINE("Sem internet"),
    BACKUP_DNS("Ligada — DNS de reserva"),
}

/**
 * Trava o Tailscale ligado (ForceEnabled + Always-on) e cuida do DNS quando o servidor cai.
 * O servidor é o DNS da tailnet; o resto da internet não passa por ele. Por isso a VPN **nunca**
 * é desligada: na queda troca-se só o DNS, pelo da Cloudflare com filtro, e o servidor continua
 * sendo testado à parte ([DnsProbe]), sem mexer na internet. Ver docs/funcionalidades/01-vpn.md.
 *
 * Sem brecha: nas duas trocas o filtro entra ANTES de o DNS do servidor sair, e só sai DEPOIS de
 * ele voltar. Nunca vale o DNS da operadora ou do Wi‑Fi.
 */
class HostMonitor(
    private val policy: PolicyManager,
    private val tailscale: TailscaleController,
) {
    private val _state = MutableStateFlow(VpnState.CONNECTING)
    val state: StateFlow<VpnState> = _state.asStateFlow()

    /** Resultado do último teste do servidor, para o admin saber por que o estado é esse. */
    private val _detail = MutableStateFlow("Ainda não testado")
    val detail: StateFlow<String> = _detail.asStateFlow()

    private var fails = 0
    private var goods = 0
    private var lastReturnAt = 0L
    private var returnFailedAt = 0L
    private val mutex = Mutex()

    /** Espera até a próxima verificação: curta enquanto há dúvida, para a troca ser rápida. */
    fun nextDelayMs(screenOn: Boolean): Long = when {
        fails > 0 -> 1_000
        goods > 0 -> 2_000
        screenOn -> 5_000
        else -> 30_000
    }

    /** Uma verificação. Chamadas simultâneas (ciclo e tela acendendo/apagando) são enfileiradas. */
    suspend fun tick(cfg: VpnConfig, screenOn: Boolean = true) = mutex.withLock { tickLocked(cfg, screenOn) }

    private suspend fun tickLocked(cfg: VpnConfig, screenOn: Boolean) {
        val pkg = cfg.tailscalePackage
        when {
            !policy.isDeviceOwner -> return set(VpnState.NO_OWNER)
            !cfg.enabled || !tailscale.isInstalled(pkg) -> {
                reset()
                policy.setTailscaleDns(pkg, enabled = true)
                io { policy.clearFilterDns() }
                policy.isBackupDnsActive = false
                if (cfg.enabled) return set(VpnState.NOT_INSTALLED)
                policy.setTailscaleForceEnabled(false, pkg)
                policy.setAlwaysOnVpn(null, false)
                return set(VpnState.DISABLED)
            }
        }
        lockOn(pkg)
        // Gravado em disco: o serviço reiniciado no meio da queda continua no DNS de reserva.
        if (policy.isBackupDnsActive) backupTick(cfg, screenOn) else normalTick(pkg)
    }

    private suspend fun normalTick(pkg: String) {
        policy.setTailscaleDns(pkg, enabled = true)
        // Um DNS privado escolhido à mão passaria por cima do DNS do servidor.
        io { policy.clearFilterDns() }

        if (tailscale.isVpnActive() && tailscale.vpnDnsAnswers()) {
            fails = 0
            _detail.value = "O DNS do servidor respondeu"
            set(VpnState.PROTECTED)
            return
        }
        if (!tailscale.isUnderlyingNetworkValidated()) {
            // Sem sinal/Wi‑Fi: não é culpa do servidor.
            fails = 0
            set(VpnState.OFFLINE)
            return
        }
        // Tailscale ainda subindo (celular ligou, app atualizado) não é queda do servidor: espera mais.
        val vpnUp = tailscale.isVpnActive()
        val max = if (vpnUp) MAX_FAILS else MAX_FAILS_VPN_DOWN
        fails++
        _detail.value = if (vpnUp) "O DNS do servidor não respondeu ($fails de $max)" else "Esperando o Tailscale conectar"
        Log.w(TAG, "${_detail.value} $fails/$max")
        set(VpnState.CONNECTING)
        if (fails < max) return
        reset()
        lastReturnAt = System.currentTimeMillis()
        if (useBackupDns(pkg)) policy.isBackupDnsActive = true
        setBackupState()
    }

    private suspend fun backupTick(cfg: VpnConfig, screenOn: Boolean) {
        val pkg = cfg.tailscalePackage
        useBackupDns(pkg) // reaplica se algo mudou; sem efeito se já está valendo
        setBackupState()

        val vpn = tailscale.vpnNetwork() ?: run {
            goods = 0
            _detail.value = "Esperando o Tailscale conectar"
            return
        }
        // Acabou de falhar ao voltar: não fica trocando o DNS de lá para cá.
        if (System.currentTimeMillis() - returnFailedAt < RETURN_COOLDOWN_MS) return
        val ready = if (DnsProbe.isIp(cfg.serverIp)) {
            // Pergunta direto ao servidor; a internet segue na Cloudflare o tempo todo.
            val problem = io { DnsProbe.problem(cfg.serverIp, vpn) }
            goods = if (problem == null) goods + 1 else 0
            _detail.value = problem ?: "O servidor respondeu ($goods de $MIN_GOODS)"
            Log.i(TAG, _detail.value)
            goods >= MIN_GOODS
        } else {
            // Sem o IP, o único teste é trocar de volta e ver. Só com a tela apagada.
            _detail.value = "Falta o IP do servidor para testar com a tela ligada"
            !screenOn && System.currentTimeMillis() - lastReturnAt >= BLIND_RETRY_MS
        }
        if (!ready) return
        reset()
        lastReturnAt = System.currentTimeMillis()
        if (returnToServer(pkg)) {
            Log.i(TAG, "Servidor voltou: DNS dele de novo")
            _detail.value = "O DNS do servidor respondeu"
            policy.isBackupDnsActive = false
            set(VpnState.PROTECTED)
        } else {
            Log.i(TAG, "Segue no DNS de reserva: ${_detail.value}")
            returnFailedAt = System.currentTimeMillis()
            useBackupDns(pkg)
        }
    }

    /** Filtro da Cloudflare primeiro; só então o Tailscale larga o DNS do servidor. */
    private suspend fun useBackupDns(pkg: String): Boolean {
        if (policy.isFilterDnsOn) {
            if (policy.setTailscaleDns(pkg, enabled = false)) waitVpnDns(present = false)
            return true
        }
        Log.w(TAG, "Servidor fora: DNS da Cloudflare com filtro")
        var ok = io { policy.setFilterDns() }
        policy.setTailscaleDns(pkg, enabled = false)
        waitVpnDns(present = false)
        // Sem WRITE_SECURE_SETTINGS o Android só aceita o filtro se já houver um DNS funcionando.
        if (!ok) ok = io { policy.setFilterDns() }
        if (!ok) {
            Log.e(TAG, "Filtro recusado: volta ao DNS do servidor para não abrir brecha")
            policy.setTailscaleDns(pkg, enabled = true)
        }
        return ok
    }

    /** DNS do servidor primeiro; o filtro só sai com ele de volta no Tailscale. */
    private suspend fun returnToServer(pkg: String): Boolean {
        policy.setTailscaleDns(pkg, enabled = true)
        if (!waitVpnDns(present = true)) {
            _detail.value = "O servidor respondeu, mas o Tailscale não voltou a usar o DNS dele"
            return false
        }
        io { policy.clearFilterDns() }
        repeat(3) {
            delay(500)
            if (tailscale.vpnDnsAnswers(timeoutMs = 2_500)) return true
        }
        _detail.value = "O servidor responde direto, mas não pelo DNS do Tailscale"
        return false
    }

    /** O Tailscale refaz a interface ao receber a política; espera até 15 s. */
    private suspend fun waitVpnDns(present: Boolean): Boolean {
        repeat(60) {
            if (!tailscale.isVpnActive()) return false
            if (tailscale.vpnHasDns() == present) return true
            delay(250)
        }
        Log.w(TAG, "O Tailscale não aplicou a troca de DNS (precisa da versão 1.78 ou mais nova)")
        return false
    }

    private fun setBackupState() = set(
        when {
            !policy.isFilterDnsOn || !tailscale.isVpnActive() -> VpnState.CONNECTING
            !tailscale.isUnderlyingNetworkValidated() -> VpnState.OFFLINE
            else -> VpnState.BACKUP_DNS
        },
    )

    private fun reset() {
        fails = 0
        goods = 0
    }

    /**
     * ForceEnabled (botão desconectar desabilitado) + Always-on SEM lockdown.
     * O lockdown quebra o DNS do aparelho inteiro com o Tailscale (testado no S25 Ultra /
     * Android 17); trocar de VPN já é impedido por DISALLOW_CONFIG_VPN.
     */
    private fun lockOn(pkg: String) {
        policy.setTailscaleForceEnabled(true, pkg)
        policy.setAlwaysOnVpn(pkg, lockdown = false)
    }

    private fun set(s: VpnState) {
        if (_state.value != s) Log.i(TAG, "Estado: ${_state.value} -> $s")
        _state.value = s
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private companion object {
        const val TAG = "HostMonitor"
        const val MAX_FAILS = 3
        const val MAX_FAILS_VPN_DOWN = 30
        const val RETURN_COOLDOWN_MS = 30_000L
        /** Respostas seguidas antes de voltar: servidor ainda ligando não faz o DNS ir e vir. */
        const val MIN_GOODS = 3
        const val BLIND_RETRY_MS = 5 * 60_000L
    }
}
