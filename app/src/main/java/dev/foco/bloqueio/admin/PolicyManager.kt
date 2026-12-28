package dev.foco.bloqueio.admin

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import dev.foco.bloqueio.data.AppConfig
import dev.foco.bloqueio.data.RuleType

/**
 * Único ponto de acesso ao [DevicePolicyManager]. Tudo é no-op seguro sem Device Owner.
 */
class PolicyManager(private val context: Context) {
    private val dpm = context.getSystemService(DevicePolicyManager::class.java)
    private val admin = BloqueioAdminReceiver.component(context)
    private val prefs = context.getSharedPreferences("policy", Context.MODE_PRIVATE)

    val isDeviceOwner: Boolean get() = dpm.isDeviceOwnerApp(context.packageName)

    /** Restrições + proteção contra desinstalação. Chamado sempre que a config muda. */
    fun applyBaseline(config: AppConfig) {
        if (!isDeviceOwner) return
        guard { dpm.setUninstallBlocked(admin, context.packageName, true) }
        val protected = config.packagesOf(RuleType.PROTECT_UNINSTALL)
        protected.forEach { pkg -> guard { dpm.setUninstallBlocked(admin, pkg, true) } }
        // Libera os que saíram da lista (removidos pelo admin).
        val previous = prefs.getStringSet(KEY_PROTECTED, emptySet()).orEmpty()
        (previous - protected).forEach { pkg -> guard { dpm.setUninstallBlocked(admin, pkg, false) } }
        prefs.edit().putStringSet(KEY_PROTECTED, protected).apply()

        val r = config.restrictions
        restriction(UserManager.DISALLOW_FACTORY_RESET, r.blockFactoryReset)
        restriction(UserManager.DISALLOW_SAFE_BOOT, r.blockSafeBoot)
        restriction(UserManager.DISALLOW_CONFIG_VPN, r.blockVpnConfig && config.vpn.enabled)
        // DNS privado escolhido à mão passaria por cima do DNS do servidor.
        restriction(UserManager.DISALLOW_CONFIG_PRIVATE_DNS, config.vpn.enabled)
        restriction(UserManager.DISALLOW_CONFIG_DATE_TIME, r.blockDateTime)
    }

    /**
     * Define o Always-on VPN. Definir um pacote também CONCEDE a permissão de VPN a ele e
     * o sistema inicia a VPN sozinho — sem a janela de consentimento, que fica bloqueada por
     * DISALLOW_CONFIG_VPN. Passar null derruba a VPN e revoga essa permissão.
     */
    fun setAlwaysOnVpn(vpnPackage: String?, lockdown: Boolean) {
        if (!isDeviceOwner) return
        val currentPkg = guard { dpm.getAlwaysOnVpnPackage(admin) }
        val currentLockdown = guard { dpm.isAlwaysOnVpnLockdownEnabled(admin) } ?: false
        if (currentPkg == vpnPackage && (vpnPackage == null || currentLockdown == lockdown)) return
        guard { dpm.setAlwaysOnVpnPackage(admin, vpnPackage, vpnPackage != null && lockdown) }
    }

    /**
     * Política gerenciada do Tailscale (MDM): `ForceEnabled` esconde/desabilita o botão de
     * desconectar no app do Tailscale.
     */
    fun setTailscaleForceEnabled(enabled: Boolean, vpnPackage: String) {
        if (!isDeviceOwner) return
        val current = guard { dpm.getApplicationRestrictions(admin, vpnPackage) } ?: Bundle()
        if (current.getBoolean(KEY_FORCE_ENABLED, false) == enabled && current.containsKey(KEY_FORCE_ENABLED)) return
        val next = Bundle(current).apply { putBoolean(KEY_FORCE_ENABLED, enabled) }
        guard { dpm.setApplicationRestrictions(admin, vpnPackage, next) }
    }

    /** O DNS de reserva está valendo. Em disco, para sobreviver a reinício do serviço. */
    var isBackupDnsActive: Boolean
        get() = prefs.getBoolean(KEY_BACKUP_DNS, false)
        set(on) {
            if (on != isBackupDnsActive) prefs.edit().putBoolean(KEY_BACKUP_DNS, on).commit()
        }

    private val privateDnsHost: String?
        get() = guard { dpm.getGlobalPrivateDnsHost(admin) }?.takeIf {
            guard { dpm.getGlobalPrivateDnsMode(admin) } == DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME
        }

    /** O DNS privado do Android está fixado na Cloudflare com filtro. */
    val isFilterDnsOn: Boolean get() = isDeviceOwner && privateDnsHost == FILTER_DNS_HOST

    /**
     * Fixa o DNS privado na Cloudflare com filtro. BLOQUEANTE.
     *
     * A API do Device Owner testa a conexão antes de aceitar, e com o servidor fora não há DNS
     * para esse teste. Por isso tenta primeiro gravar a configuração direto (WRITE_SECURE_SETTINGS),
     * o que exige soltar por um instante a trava de DNS privado.
     */
    fun setFilterDns(): Boolean {
        if (!isDeviceOwner || isFilterDnsOn) return isDeviceOwner
        restriction(UserManager.DISALLOW_CONFIG_PRIVATE_DNS, false)
        try {
            for (attempt in 1..3) {
                val written = guard {
                    val cr = context.contentResolver
                    Settings.Global.putString(cr, "private_dns_specifier", FILTER_DNS_HOST) &&
                        Settings.Global.putString(cr, "private_dns_mode", "hostname")
                }
                if (written == true && isFilterDnsOn) return true
                Thread.sleep(200)
            }
            return guard { dpm.setGlobalPrivateDnsModeSpecifiedHost(admin, FILTER_DNS_HOST) } ==
                DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR
        } finally {
            restriction(UserManager.DISALLOW_CONFIG_PRIVATE_DNS, true)
        }
    }

    /** Tira qualquer DNS privado fixo: volta a valer o DNS que o Tailscale entrega. BLOQUEANTE. */
    fun clearFilterDns() {
        if (!isDeviceOwner || privateDnsHost == null) return
        guard { dpm.setGlobalPrivateDnsModeOpportunistic(admin) }
    }

    /**
     * Política gerenciada do Tailscale: "always" usa o DNS da tailnet, "never" o ignora. Nunca
     * apagar a chave para voltar ao normal: o Tailscale grava o último valor nas preferências
     * dele e, sem a chave, continuaria em "never". Retorna se mudou algo.
     */
    fun setTailscaleDns(vpnPackage: String, enabled: Boolean): Boolean {
        if (!isDeviceOwner) return false
        val current = guard { dpm.getApplicationRestrictions(admin, vpnPackage) } ?: Bundle()
        val value = if (enabled) "always" else "never"
        if (current.getString(KEY_TAILSCALE_DNS) == value) return false
        val next = Bundle(current).apply { putString(KEY_TAILSCALE_DNS, value) }
        guard { dpm.setApplicationRestrictions(admin, vpnPackage, next) }
        return true
    }

    /**
     * Sincroniza a suspensão: suspende [desired] e libera o que o app suspendeu antes e não
     * está mais na lista. Nunca mexe em apps suspensos por outra origem.
     */
    fun syncSuspended(desired: Set<String>) {
        if (!isDeviceOwner) return
        val previous = prefs.getStringSet(KEY_SUSPENDED, emptySet()).orEmpty()
        val toSuspend = desired - previous
        val toRelease = previous - desired
        val failed = mutableSetOf<String>()
        if (toSuspend.isNotEmpty()) {
            guard { dpm.setPackagesSuspended(admin, toSuspend.toTypedArray(), true) }
                ?.let { failed += it }
        }
        if (toRelease.isNotEmpty()) {
            guard { dpm.setPackagesSuspended(admin, toRelease.toTypedArray(), false) }
        }
        prefs.edit().putStringSet(KEY_SUSPENDED, desired - failed).apply()
    }

    /**
     * Estado REAL (não um registro próprio): o Hub está ativo se o alias está ligado e o botão
     * Início resolve para ele. Uma atualização do app apaga a preferência de launcher, e o
     * próximo ciclo do serviço a reaplica.
     */
    val isHubActive: Boolean get() = isHubAliasOn() && homeIsHub()

    private fun isHubAliasOn() = context.packageManager.getComponentEnabledSetting(ComponentName(context, HUB_ALIAS)) ==
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    private fun homeIsHub(): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == context.packageName
    }

    /**
     * Hub do descanso como tela inicial obrigatória: liga o alias HOME e, como Device Owner,
     * fixa-o como launcher preferido. Desligar devolve o launcher do usuário.
     * (Não usa lock task: nele o painel de controles rápidos fica desativado.)
     */
    fun setHubAsHome(enabled: Boolean) {
        if (enabled && isHubActive) return
        if (!enabled && !isHubAliasOn() && !homeIsHub()) return
        val alias = ComponentName(context, HUB_ALIAS)
        context.packageManager.setComponentEnabledSetting(
            alias,
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
        if (isDeviceOwner) {
            if (enabled) {
                val filter = IntentFilter(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addCategory(Intent.CATEGORY_DEFAULT)
                }
                guard { dpm.addPersistentPreferredActivity(admin, filter, alias) }
            } else {
                guard { dpm.clearPackagePersistentPreferredActivities(admin, context.packageName) }
            }
        }
    }

    /** Remove o Device Owner (somente pelo Admin). Libera tudo antes. */
    fun removeProtection() {
        if (!isDeviceOwner) return
        setHubAsHome(false)
        syncSuspended(emptySet())
        // No meio de uma queda, deixa a ordem de voltar ao DNS do servidor (ver setTailscaleDns).
        val tailscale = Bundle().apply { if (isBackupDnsActive) putString(KEY_TAILSCALE_DNS, "always") }
        clearFilterDns()
        isBackupDnsActive = false
        guard { dpm.setAlwaysOnVpnPackage(admin, null, false) }
        guard { dpm.setApplicationRestrictions(admin, "com.tailscale.ipn", tailscale) }
        listOf(
            UserManager.DISALLOW_FACTORY_RESET, UserManager.DISALLOW_SAFE_BOOT,
            UserManager.DISALLOW_CONFIG_VPN, UserManager.DISALLOW_CONFIG_DATE_TIME,
            UserManager.DISALLOW_CONFIG_PRIVATE_DNS,
        ).forEach { restriction(it, false) }
        prefs.getStringSet(KEY_PROTECTED, emptySet()).orEmpty()
            .forEach { pkg -> guard { dpm.setUninstallBlocked(admin, pkg, false) } }
        guard { dpm.setUninstallBlocked(admin, context.packageName, false) }
        @Suppress("DEPRECATION")
        guard { dpm.clearDeviceOwnerApp(context.packageName) }
    }

    private fun restriction(key: String, on: Boolean) = guard {
        if (on) dpm.addUserRestriction(admin, key) else dpm.clearUserRestriction(admin, key)
    }

    private inline fun <T> guard(block: () -> T): T? =
        try {
            block()
        } catch (e: Exception) {
            Log.w("PolicyManager", "Falha em chamada de Device Owner", e)
            null
        }

    private companion object {
        const val KEY_SUSPENDED = "suspended"
        const val KEY_PROTECTED = "protected"
        const val KEY_FORCE_ENABLED = "ForceEnabled"
        const val KEY_TAILSCALE_DNS = "UseTailscaleDNSSettings"
        const val KEY_BACKUP_DNS = "backup_dns"
        /** 1.1.1.1 for Families: bloqueia malware e conteúdo adulto (os mesmos 1.1.1.3 / 1.0.0.3). */
        const val FILTER_DNS_HOST = "family.cloudflare-dns.com"
        const val KEY_HUB = "hub_active"
        const val HUB_ALIAS = "dev.foco.bloqueio.ui.HubHome"
    }
}
