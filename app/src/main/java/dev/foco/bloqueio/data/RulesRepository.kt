package dev.foco.bloqueio.data

import android.content.Context
import dev.foco.bloqueio.security.AdminSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Fonte única das regras e configurações.
 *
 * Invariante de segurança (docs/funcionalidades/09-permissoes.md):
 * o usuário só ADICIONA; editar/remover exige [AdminSession]. Exceção: pasta segura.
 */
object RulesRepository {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private lateinit var file: File
    private val _config = MutableStateFlow(AppConfig())
    val config: StateFlow<AppConfig> = _config.asStateFlow()

    fun init(context: Context) {
        file = File(context.filesDir, "rules.json")
        _config.value = runCatching { json.decodeFromString<AppConfig>(file.readText()) }
            .getOrElse { Defaults.initialConfig(System.currentTimeMillis()).also(::persist) }
    }

    // ---------- Usuário (append-only) ----------

    fun addRule(packageName: String, type: RuleType) = mutate { c ->
        if (c.rules.any { it.packageName == packageName && it.type == type }) c
        else c.copy(
            rules = c.rules + Rule(
                packageName.trim(), type, System.currentTimeMillis(), AdminSession.isUnlocked(),
            ),
        )
    }

    /**
     * Iniciar um foco é livre. Depois de começar, ele não muda até o fim: trocar o nível ou a
     * duração (para mais ou para menos) exige o admin (docs/funcionalidades/05-foco.md).
     */
    fun startFocus(level: FocusLevel, minutes: Int) = mutate { c ->
        require(minutes in 1..(24 * 60)) { "Escolha entre 1 minuto e 24 horas." }
        val now = System.currentTimeMillis()
        if (c.focus.isActive(now)) AdminSession.require()
        c.copy(focus = Focus(level, now + minutes * 60_000L, startedAt = now))
    }

    /** Voltar a contar como jogo um app que o admin tinha tirado. Aperta a regra: livre. */
    fun restoreAutoGame(pkg: String) = mutate { c -> c.copy(notGames = c.notGames - pkg) }

    // ---------- Pasta segura (livre para o usuário) ----------

    fun addToSecureFolder(pkg: String) = mutate { c ->
        if (pkg in c.secureFolder) c else c.copy(secureFolder = c.secureFolder + pkg)
    }

    fun removeFromSecureFolder(pkg: String) = mutate { c -> c.copy(secureFolder = c.secureFolder - pkg) }

    // ---------- Somente admin ----------

    fun removeRule(rule: Rule) = mutate { c ->
        AdminSession.require()
        c.copy(rules = c.rules - rule)
    }

    fun endFocus() = mutate { c ->
        AdminSession.require()
        c.copy(focus = Focus())
    }

    /** Tira da cota de jogos um app que o Android marca como jogo. */
    fun excludeAutoGame(pkg: String) = mutate { c ->
        AdminSession.require()
        if (pkg in c.notGames) c else c.copy(notGames = c.notGames + pkg)
    }

    /**
     * Liga ou desliga uma opção do Admin. Ao desligar, [reenableAt] (epoch ms) agenda a volta;
     * null = só quando alguém ligar de novo. Ligar à mão cancela o agendamento.
     */
    fun setToggle(toggle: Toggle, on: Boolean, reenableAt: Long? = null) = mutate { c ->
        AdminSession.require()
        val next = toggle.set(c, on)
        next.copy(
            reenableAt = if (on || reenableAt == null) c.reenableAt - toggle else c.reenableAt + (toggle to reenableAt),
        )
    }

    fun adminUpdate(transform: (AppConfig) -> AppConfig) = mutate { c ->
        AdminSession.require()
        transform(c)
    }

    // ---------- Interno (sistema) ----------

    /** Expira o foco quando o tempo acaba. Não exige admin: não afrouxa nada antes do prazo. */
    fun expireFocusIfNeeded(now: Long) {
        val f = _config.value.focus
        if (f.level != FocusLevel.OFF && f.until <= now) mutate { it.copy(focus = Focus()) }
    }

    /** Religa as opções cujo horário chegou. Não exige admin: só aperta as regras. */
    fun reenableDue(now: Long) {
        val due = _config.value.reenableAt.filterValues { it <= now }.keys
        if (due.isEmpty()) return
        mutate { c -> due.fold(c) { acc, t -> t.set(acc, true) }.copy(reenableAt = c.reenableAt - due) }
    }

    @Synchronized
    private fun mutate(block: (AppConfig) -> AppConfig) {
        val next = block(_config.value)
        if (next != _config.value) {
            _config.value = next
            persist(next)
        }
    }

    private fun persist(c: AppConfig) {
        val tmp = File(file.parentFile, "rules.json.tmp")
        tmp.writeText(json.encodeToString(AppConfig.serializer(), c))
        tmp.renameTo(file)
    }
}
