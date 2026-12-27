package dev.foco.bloqueio.data

import kotlinx.serialization.Serializable

@Serializable
enum class RuleType(val title: String) {
    BLOCK("Sempre bloqueados"),
    PROTECT_UNINSTALL("Protegidos contra desinstalação"),
    SOCIAL("Redes sociais (cota)"),
    GAME("Jogos (cota)"),
    ESSENTIAL("Essenciais (liberados no horário)"),
}

/** Regra por nome de pacote: continua valendo mesmo se o app for desinstalado. */
@Serializable
data class Rule(
    val packageName: String,
    val type: RuleType,
    val createdAt: Long,
    val addedByAdmin: Boolean = false,
)

@Serializable
/** Do mais leve ao mais rígido. LOCK = celular travado nos essenciais (como o descanso). */
enum class FocusLevel { OFF, PARTIAL, TOTAL, LOCK }

@Serializable
data class Focus(val level: FocusLevel = FocusLevel.OFF, val until: Long = 0L, val startedAt: Long = 0L) {
    fun isActive(now: Long) = level != FocusLevel.OFF && until > now
}

@Serializable
data class Schedule(
    val enabled: Boolean = true,
    /** Minutos desde 00:00. Padrão 20:00 → 04:00. */
    val startMinute: Int = 20 * 60,
    val endMinute: Int = 4 * 60,
    /** Pausa feita pelo Admin no Hub (epoch ms). Enquanto no futuro, o descanso não vale. */
    val pausedUntil: Long = 0L,
    /** Quando a pausa começou (para a barra da Now Bar). */
    val pausedAt: Long = 0L,
)

@Serializable
data class Quotas(
    val socialMinutes: Int = 20,
    val gamesMinutes: Int = 20,
    /** Desligada: a categoria não conta nem bloqueia por cota (foco e descanso continuam valendo). */
    val socialEnabled: Boolean = true,
    val gamesEnabled: Boolean = true,
)

@Serializable
data class VpnConfig(
    val enabled: Boolean = true,
    val tailscalePackage: String = "com.tailscale.ipn",
    /** Falhas seguidas (sem internet pela VPN com a rede física ok) antes de desconectar. */
    val failThreshold: Int = 4,
    val retryMinutes: Int = 5,
    /**
     * Testar a volta do servidor só com a tela apagada. O teste liga o Tailscale, e enquanto ele
     * está ligado com o servidor fora não passa internet; com a tela apagada ninguém percebe.
     */
    val probeOnlyScreenOff: Boolean = true,
    /**
     * Servidor fora: manter a VPN e trocar só o DNS dele pelo da Cloudflare que bloqueia malware e
     * pornografia. Se nem assim houver internet, a VPN é desligada e o filtro continua valendo.
     */
    val backupDns: Boolean = true,
)

@Serializable
data class Restrictions(
    val blockFactoryReset: Boolean = true,
    val blockSafeBoot: Boolean = true,
    val blockVpnConfig: Boolean = true,
    val blockDateTime: Boolean = true,
)

@Serializable
data class AppConfig(
    val rules: List<Rule> = emptyList(),
    val secureFolder: List<String> = emptyList(),
    val focus: Focus = Focus(),
    val schedule: Schedule = Schedule(),
    val quotas: Quotas = Quotas(),
    val vpn: VpnConfig = VpnConfig(),
    val restrictions: Restrictions = Restrictions(),
    /** Apps que o Android marca como jogo mas que o admin disse que não são (ex.: nível de bolha). */
    val notGames: List<String> = emptyList(),
    /** Opções desligadas pelo admin com hora para religar sozinhas (epoch ms). */
    val reenableAt: Map<Toggle, Long> = emptyMap(),
) {
    fun packagesOf(type: RuleType): Set<String> =
        rules.asSequence().filter { it.type == type }.map { it.packageName }.toSet()
}

/** Opções liga/desliga do Admin que podem religar sozinhas num horário escolhido. */
@Serializable
enum class Toggle(val label: String) {
    SOCIAL_QUOTA("Cota de redes sociais"),
    GAMES_QUOTA("Cota de jogos"),
    SCHEDULE("Horário de descanso"),
    VPN("Trava da VPN"),
    FACTORY_RESET("Bloquear reset de fábrica"),
    SAFE_BOOT("Bloquear modo seguro"),
    VPN_CONFIG("Bloquear configuração de VPN"),
    DATE_TIME("Bloquear data e hora"),
    ;

    fun isOn(c: AppConfig): Boolean = when (this) {
        SOCIAL_QUOTA -> c.quotas.socialEnabled
        GAMES_QUOTA -> c.quotas.gamesEnabled
        SCHEDULE -> c.schedule.enabled
        VPN -> c.vpn.enabled
        FACTORY_RESET -> c.restrictions.blockFactoryReset
        SAFE_BOOT -> c.restrictions.blockSafeBoot
        VPN_CONFIG -> c.restrictions.blockVpnConfig
        DATE_TIME -> c.restrictions.blockDateTime
    }

    fun set(c: AppConfig, on: Boolean): AppConfig = when (this) {
        SOCIAL_QUOTA -> c.copy(quotas = c.quotas.copy(socialEnabled = on))
        GAMES_QUOTA -> c.copy(quotas = c.quotas.copy(gamesEnabled = on))
        SCHEDULE -> c.copy(schedule = c.schedule.copy(enabled = on))
        VPN -> c.copy(vpn = c.vpn.copy(enabled = on))
        FACTORY_RESET -> c.copy(restrictions = c.restrictions.copy(blockFactoryReset = on))
        SAFE_BOOT -> c.copy(restrictions = c.restrictions.copy(blockSafeBoot = on))
        VPN_CONFIG -> c.copy(restrictions = c.restrictions.copy(blockVpnConfig = on))
        DATE_TIME -> c.copy(restrictions = c.restrictions.copy(blockDateTime = on))
    }
}

object Defaults {
    val SOCIAL = listOf(
        "com.instagram.android",
        "com.instagram.barcelona", // Threads
        "com.facebook.katana",
        "com.facebook.lite",
        "com.zhiliaoapp.musically", // TikTok
        "com.ss.android.ugc.trill",
        "com.google.android.youtube",
        "com.kwai.video",
        "com.twitter.android",
        "com.snapchat.android",
        "com.reddit.frontpage",
        "com.pinterest",
    )

    val ESSENTIAL = listOf(
        "com.samsung.android.dialer", "com.google.android.dialer", "com.android.dialer",
        "com.samsung.android.messaging", "com.google.android.apps.messaging",
        "com.samsung.android.app.contacts", "com.google.android.contacts",
        "com.sec.android.app.clockpackage", "com.google.android.deskclock",
        "com.sec.android.app.camera", "com.google.android.GoogleCamera",
        "com.google.android.apps.maps", "com.waze",
        "com.android.settings",
        "com.tailscale.ipn",
    )

    fun initialConfig(now: Long) = AppConfig(
        rules = SOCIAL.map { Rule(it, RuleType.SOCIAL, now, addedByAdmin = true) } +
            ESSENTIAL.map { Rule(it, RuleType.ESSENTIAL, now, addedByAdmin = true) },
    )
}
