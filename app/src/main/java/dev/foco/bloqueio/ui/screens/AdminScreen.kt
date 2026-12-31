package dev.foco.bloqueio.ui.screens

import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.RemoveModerator
import androidx.compose.material.icons.rounded.Stop
import dev.foco.bloqueio.ui.components.ChoiceChips
import dev.foco.bloqueio.ui.components.Tint
import dev.foco.bloqueio.ui.components.TintedButton
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.ui.semantics.Role
import dev.foco.bloqueio.ui.theme.Radius
import dev.foco.bloqueio.ui.components.UiMessages
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.foco.bloqueio.admin.PolicyManager
import dev.foco.bloqueio.data.AppConfig
import dev.foco.bloqueio.data.Toggle
import dev.foco.bloqueio.data.RulesRepository
import dev.foco.bloqueio.enforce.ScheduleWindow
import dev.foco.bloqueio.security.AdminSession
import dev.foco.bloqueio.security.PasswordVault
import dev.foco.bloqueio.service.GuardState
import dev.foco.bloqueio.ui.components.AlertField
import dev.foco.bloqueio.ui.components.Cell
import dev.foco.bloqueio.ui.components.GroupedSection
import dev.foco.bloqueio.ui.components.IconTile
import dev.foco.bloqueio.ui.components.IosAlert
import dev.foco.bloqueio.ui.components.SwitchCell
import dev.foco.bloqueio.ui.components.LargeTitleScaffold
import dev.foco.bloqueio.ui.components.PrimaryButton
import dev.foco.bloqueio.ui.components.SegmentedControl
import dev.foco.bloqueio.ui.components.StepperCell
import dev.foco.bloqueio.ui.components.TextButtonIos
import dev.foco.bloqueio.ui.components.TextFieldCell
import dev.foco.bloqueio.ui.theme.Bloqueio
import dev.foco.bloqueio.ui.theme.BloqueioType
import dev.foco.bloqueio.vpn.DnsProbe
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter
import java.time.ZoneId
import java.time.Instant

@Composable
fun AdminScreen(vault: PasswordVault) {
    if (rememberAdminUnlocked()) AdminPanel(vault) else AdminLogin(vault)
}

// ---------------------------------------------------------------- Login

@Composable
private fun AdminLogin(vault: PasswordVault) {
    var pw by remember { mutableStateOf("") }
    var minutesIdx by remember { mutableIntStateOf(1) }
    var error by remember { mutableStateOf<String?>(null) }
    var recovering by remember { mutableStateOf(false) }
    var newCode by remember { mutableStateOf<String?>(null) }
    val minutes = listOf(5, 15, 30)
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    // Muda a cada tentativa, para o registro abaixo ser relido.
    var attempts by remember { mutableIntStateOf(0) }
    val haptic = LocalHapticFeedback.current

    // PBKDF2 (120 mil iterações) roda fora da thread principal; o botão mostra o progresso.
    fun tryUnlock() {
        if (pw.isEmpty() || busy) return
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.Default) { vault.verify(pw) }
            busy = false
            attempts++
            // Sempre esvazia: o que sobrasse escondido se juntaria à próxima tentativa, e a senha
            // certa seria recusada.
            pw = ""
            when (r) {
                PasswordVault.Result.Ok -> {
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    AdminSession.unlock(minutes[minutesIdx])
                }
                PasswordVault.Result.Wrong -> {
                    haptic.performHapticFeedback(HapticFeedbackType.Reject)
                    error = "Senha incorreta."
                }
                is PasswordVault.Result.LockedOut -> {
                    haptic.performHapticFeedback(HapticFeedbackType.Reject)
                    error = "Muitas tentativas. Tente em ${r.seconds} s."
                }
            }
        }
    }

    // Saiu do app no meio da digitação: não deixa um pedaço de senha para trás.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { pw = "" }

    LargeTitleScaffold("Admin") {
        Column(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            IconTile(Icons.Rounded.Lock, Bloqueio.colors.gray, size = 64.dp)
            Spacer(Modifier.height(12.dp))
            Text(
                "Digite a senha mestra para editar as regras temporariamente.",
                style = BloqueioType.callout, color = Bloqueio.colors.secondaryLabel, textAlign = TextAlign.Center,
            )
        }
        GroupedSection(footer = error) {
            TextFieldCell(
                pw, { pw = it; error = null }, "Senha mestra", secure = true,
                imeAction = ImeAction.Done, onImeAction = ::tryUnlock,
            )
        }
        GroupedSection(header = "Desbloquear por") {
            Column(Modifier.padding(16.dp)) {
                ChoiceChips(minutes.map { "$it min" }, minutesIdx, { minutesIdx = it })
            }
        }
        Spacer(Modifier.height(24.dp))
        PrimaryButton(
            if (busy) "Verificando…" else "Desbloquear",
            enabled = pw.isNotEmpty(),
            icon = Icons.Rounded.LockOpen,
            loading = busy,
            onClick = ::tryUnlock,
        )
        Spacer(Modifier.height(10.dp))
        TintedButton("Esqueci a senha", icon = Icons.Rounded.Key) { recovering = true }
        PasswordLog(remember(attempts) { vault.lastChange() }, remember(attempts) { vault.failedAttempts() })
    }

    if (recovering) {
        var code by remember { mutableStateOf("") }
        var np by remember { mutableStateOf("") }
        var np2 by remember { mutableStateOf("") }
        var msg by remember { mutableStateOf<String?>(null) }
        IosAlert(
            title = "Redefinir senha",
            message = msg ?: "Use o código de recuperação que você anotou ao configurar o app.",
            onDismiss = { recovering = false },
            content = {
                AlertField(code, { code = it }, "XXXXX-XXXXX-XXXXX-XXXXX")
                AlertField(np, { np = it }, "Nova senha", secure = true)
                AlertField(np2, { np2 = it }, "Repetir nova senha", secure = true)
            },
        ) {
            TextButtonIos(if (busy) "Verificando…" else "Redefinir") {
                if (busy) return@TextButtonIos
                if (np.length < PasswordVault.MIN_LENGTH) {
                    msg = "A nova senha precisa de ${PasswordVault.MIN_LENGTH}+ caracteres."
                } else if (np != np2) {
                    msg = "As senhas novas não são iguais."
                } else {
                    busy = true
                    scope.launch {
                        val c = withContext(Dispatchers.Default) { vault.resetWithRecovery(code, np) }
                        busy = false
                        attempts++
                        if (c == null) msg = "Código inválido (ou muitas tentativas)." else {
                            recovering = false
                            newCode = c
                        }
                    }
                }
            }
            TextButtonIos("Cancelar", color = Bloqueio.colors.secondaryLabel) { recovering = false }
        }
    }

    newCode?.let { code ->
        NewRecoveryCodeAlert(code) { newCode = null }
    }
}

/**
 * Visível sem senha, de propósito: se a senha "não funciona" e a data não mudou, ela continua a
 * mesma e o erro é de digitação; se a data mudou, alguém a trocou.
 */
@Composable
private fun PasswordLog(change: PasswordVault.LastChange?, fails: Int) {
    GroupedSection(header = "Registro da senha", footer = "Atualizar o app não muda a senha nem este registro.") {
        Cell(
            if (change?.origin == PasswordVault.Origin.CREATED) "Senha criada" else "Última troca de senha",
            subtitle = change?.let {
                val t = Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault())
                "${DateTimeFormatter.ofPattern("dd/MM/yyyy 'às' HH:mm").format(t)}, ${it.origin.label}"
            } ?: "Nenhuma desde que o registro começou (versão 1.0.6)",
        )
        Cell("Tentativas erradas", subtitle = "Desde a última vez que alguém acertou", value = "$fails", showDivider = false)
    }
}

@Composable
private fun NewRecoveryCodeAlert(code: String, onDismiss: () -> Unit) {
    IosAlert(
        title = "Novo código de recuperação",
        message = "O código antigo deixou de valer. Anote este:",
        onDismiss = {},
        content = {
            SelectionContainer {
                Text(code, style = BloqueioType.headline.copy(fontFamily = FontFamily.Monospace), color = Bloqueio.colors.label)
            }
        },
    ) {
        TextButtonIos("Já anotei", onClick = onDismiss)
    }
}

// ---------------------------------------------------------------- Painel

@Composable
private fun AdminPanel(vault: PasswordVault) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val config by RulesRepository.config.collectAsState()
    val until by AdminSession.unlockedUntil.collectAsState()
    val now by rememberNow()
    val policy = remember { PolicyManager(context) }
    var changingPw by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var editingTime by remember { mutableStateOf<TimeField?>(null) }
    // Opção que acabou de ser desligada: pergunta quando religar.
    var askReenable by remember { mutableStateOf<Toggle?>(null) }
    var pickReenableTime by remember { mutableStateOf<Toggle?>(null) }

    fun update(t: (AppConfig) -> AppConfig) = runGuarded(context) { RulesRepository.adminUpdate(t) }

    /** Ligar é imediato; desligar pergunta quando a opção deve voltar. */
    fun toggle(t: Toggle, on: Boolean) {
        if (on) runGuarded(context) { RulesRepository.setToggle(t, true) } else askReenable = t
    }

    fun turnOff(t: Toggle, at: Long?) {
        askReenable = null
        pickReenableTime = null
        runGuarded(context) {
            RulesRepository.setToggle(t, false, at)
            UiMessages.info(if (at == null) "${t.label}: desligado até você ligar de novo." else "${t.label}: religa ${reenableText(at)}.")
        }
    }

    @Composable
    fun ToggleCell(t: Toggle, title: String, subtitle: String? = null, showDivider: Boolean = true) {
        val at = config.reenableAt[t]
        SwitchCell(
            title, t.isOn(config), { v -> toggle(t, v) },
            subtitle = if (!t.isOn(config) && at != null) "Religa ${reenableText(at)}" else subtitle,
            showDivider = showDivider,
        )
    }

    val left = ((until - now) / 1000).coerceAtLeast(0)
    LargeTitleScaffold("Admin") {
        // Estado da sessão com rótulo; "Bloquear" é secundário, não o botão principal da tela.
        UnlockedChip("%d:%02d".format(left / 60, left % 60)) { AdminSession.lock() }

        // Cotas
        val q = config.quotas
        GroupedSection(
            header = "Cotas diárias",
            footer = "Com a cota desligada, a categoria não conta tempo nem é bloqueada por cota. Foco e descanso continuam valendo.",
        ) {
            ToggleCell(Toggle.SOCIAL_QUOTA, "Redes sociais")
            if (q.socialEnabled) {
                StepperCell("Limite por dia", "${q.socialMinutes} min", {
                    update { it.copy(quotas = it.quotas.copy(socialMinutes = (it.quotas.socialMinutes - 5).coerceAtLeast(0))) }
                }, {
                    update { it.copy(quotas = it.quotas.copy(socialMinutes = (it.quotas.socialMinutes + 5).coerceAtMost(240))) }
                })
            }
            ToggleCell(Toggle.GAMES_QUOTA, "Jogos", showDivider = q.gamesEnabled)
            if (q.gamesEnabled) {
                StepperCell("Limite por dia", "${q.gamesMinutes} min", {
                    update { it.copy(quotas = it.quotas.copy(gamesMinutes = (it.quotas.gamesMinutes - 5).coerceAtLeast(0))) }
                }, {
                    update { it.copy(quotas = it.quotas.copy(gamesMinutes = (it.quotas.gamesMinutes + 5).coerceAtMost(240))) }
                }, showDivider = false)
            }
        }

        // Horário
        val sch = config.schedule
        GroupedSection(header = "Horário de descanso", footer = "Só apps essenciais funcionam dentro da janela.") {
            ToggleCell(Toggle.SCHEDULE, "Ativado")
            // Seletor de horário em vez de −/+ de 30 min; só salva ao confirmar.
            Cell(
                "Início", value = ScheduleWindow.format(sch.startMinute), valueColor = Bloqueio.colors.accent,
                onClick = { editingTime = TimeField.START },
            )
            Cell(
                "Fim", value = ScheduleWindow.format(sch.endMinute), valueColor = Bloqueio.colors.accent,
                showDivider = false, onClick = { editingTime = TimeField.END },
            )
        }

        // Foco
        if (config.focus.isActive(now)) {
            GroupedSection(header = "Foco", footer = "O foco em andamento termina na hora.") {
                Column(Modifier.padding(16.dp)) {
                    TintedButton("Encerrar foco agora", tint = Tint.Danger, icon = Icons.Rounded.Stop) {
                        runGuarded(context) { RulesRepository.endFocus() }
                    }
                }
            }
        }

        // VPN
        VpnSection(config, ::update) { ToggleCell(Toggle.VPN, "Travar VPN no Tailscale") }

        // Restrições
        val r = config.restrictions
        GroupedSection(header = "Restrições do sistema", footer = "Valem enquanto a proteção do sistema estiver ativa.") {
            ToggleCell(Toggle.FACTORY_RESET, "Bloquear reset de fábrica", "Ninguém apaga o celular pelas Configurações.")
            ToggleCell(Toggle.SAFE_BOOT, "Bloquear modo seguro", "O modo seguro desligaria o Bloqueio ao reiniciar.")
            ToggleCell(Toggle.VPN_CONFIG, "Bloquear configuração de VPN", "Impede adicionar ou trocar de VPN.")
            ToggleCell(
                Toggle.DATE_TIME, "Bloquear data e hora", "Mudar o relógio burlaria o horário de descanso e as cotas.",
                showDivider = false,
            )
        }

        // Senha e proteção
        GroupedSection(header = "Segurança") {
            Cell("Trocar senha mestra", chevron = true, showDivider = false, onClick = { changingPw = true })
        }
        // Destrutivo: botão tingido de vermelho, nunca o principal da tela (HIG › Buttons).
        GroupedSection(
            header = "Proteção do sistema",
            footer = if (policy.isDeviceOwner) {
                "Libera a trava da VPN, as pausas de apps e a desinstalação do Bloqueio."
            } else {
                "A proteção do sistema não está ativa."
            },
        ) {
            Column(Modifier.padding(16.dp)) {
                TintedButton(
                    "Remover proteção do dispositivo…",
                    tint = Tint.Danger,
                    icon = Icons.Rounded.RemoveModerator,
                    enabled = policy.isDeviceOwner,
                ) { confirmRemove = true }
            }
        }
    }

    editingTime?.let { field ->
        val current = if (field == TimeField.START) config.schedule.startMinute else config.schedule.endMinute
        TimePickerAlert(
            title = if (field == TimeField.START) "Início do descanso" else "Fim do descanso",
            initialMinute = current,
            onDismiss = { editingTime = null },
            onConfirm = { minute ->
                editingTime = null
                update {
                    it.copy(
                        schedule = if (field == TimeField.START) {
                            it.schedule.copy(startMinute = minute)
                        } else {
                            it.schedule.copy(endMinute = minute)
                        },
                    )
                }
            },
        )
    }

    if (changingPw) {
        var cur by remember { mutableStateOf("") }
        var np by remember { mutableStateOf("") }
        var np2 by remember { mutableStateOf("") }
        var msg by remember { mutableStateOf<String?>(null) }
        IosAlert("Trocar senha", msg, onDismiss = { changingPw = false }, content = {
            AlertField(cur, { cur = it }, "Senha atual", secure = true)
            AlertField(np, { np = it }, "Nova senha", secure = true)
            AlertField(np2, { np2 = it }, "Repetir nova senha", secure = true)
        }) {
            TextButtonIos(if (busy) "Salvando…" else "Salvar") {
                if (busy) return@TextButtonIos
                if (np.length < PasswordVault.MIN_LENGTH) {
                    msg = "Mínimo de ${PasswordVault.MIN_LENGTH} caracteres."
                    return@TextButtonIos
                }
                if (np != np2) {
                    msg = "As senhas novas não são iguais."
                    return@TextButtonIos
                }
                busy = true
                scope.launch {
                    val res = withContext(Dispatchers.Default) { vault.change(cur, np) }
                    busy = false
                    when (res) {
                        PasswordVault.Result.Ok -> {
                            changingPw = false
                            UiMessages.info("Senha mestra alterada.")
                        }
                        PasswordVault.Result.Wrong -> {
                            cur = ""
                            msg = "Senha atual incorreta."
                        }
                        is PasswordVault.Result.LockedOut -> msg = "Aguarde ${res.seconds} s."
                    }
                }
            }
            TextButtonIos("Cancelar", color = Bloqueio.colors.secondaryLabel) { changingPw = false }
        }
    }

    askReenable?.let { t ->
        IosAlert(
            "Religar quando?",
            "${t.label} vai ser desligado. Escolha quando ele volta a valer sozinho.",
            onDismiss = { askReenable = null },
        ) {
            TextButtonIos("Em 15 minutos") { turnOff(t, System.currentTimeMillis() + 15 * 60_000L) }
            TextButtonIos("Em 1 hora") { turnOff(t, System.currentTimeMillis() + 60 * 60_000L) }
            TextButtonIos("Escolher horário…") { askReenable = null; pickReenableTime = t }
            TextButtonIos("Até eu ligar de novo") { turnOff(t, null) }
            TextButtonIos("Cancelar", color = Bloqueio.colors.secondaryLabel) { askReenable = null }
        }
    }

    pickReenableTime?.let { t ->
        val nowTime = java.time.LocalTime.now()
        TimePickerAlert(
            "Religar às",
            initialMinute = ((nowTime.hour + 1) % 24) * 60 + nowTime.minute,
            onDismiss = { pickReenableTime = null },
        ) { minute -> turnOff(t, nextOccurrence(minute)) }
    }

    if (confirmRemove) {
        IosAlert(
            "Remover proteção?",
            "A trava da VPN, os bloqueios e as restrições são liberados e o Bloqueio pode ser desinstalado. Para ativar de novo, será preciso configurar pelo PC.",
            onDismiss = { confirmRemove = false },
        ) {
            TextButtonIos("Remover", color = Bloqueio.colors.danger) {
                policy.removeProtection()
                confirmRemove = false
                UiMessages.info("Proteção do sistema removida. Agora o Bloqueio pode ser desinstalado.")
            }
            TextButtonIos("Cancelar", color = Bloqueio.colors.secondaryLabel) { confirmRemove = false }
        }
    }
}

/** Próxima vez que o relógio marca [minute] (hoje, ou amanhã se já passou). */
private fun nextOccurrence(minute: Int): Long {
    val now = java.time.ZonedDateTime.now()
    var t = now.withHour(minute / 60).withMinute(minute % 60).withSecond(0).withNano(0)
    if (!t.isAfter(now)) t = t.plusDays(1)
    return t.toInstant().toEpochMilli()
}

/** "às 15:30" hoje, "amanhã às 08:00" no dia seguinte. */
private fun reenableText(at: Long): String {
    val zone = java.time.ZoneId.systemDefault()
    val t = java.time.Instant.ofEpochMilli(at).atZone(zone)
    val days = java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(zone), t.toLocalDate())
    val hm = "%02d:%02d".format(t.hour, t.minute)
    return when (days) {
        0L -> "às $hm"
        1L -> "amanhã às $hm"
        else -> "em %02d/%02d às %s".format(t.dayOfMonth, t.monthValue, hm)
    }
}

@Composable
private fun VpnSection(config: AppConfig, update: ((AppConfig) -> AppConfig) -> Unit, lockCell: @Composable () -> Unit) {
    val saved = config.vpn.serverIp
    var ip by remember(saved) { mutableStateOf(saved) }
    val detail by GuardState.vpnDetail.collectAsState()
    val valid = ip.isEmpty() || DnsProbe.isIp(ip)
    GroupedSection(
        header = "VPN Tailscale",
        footer = when {
            !valid -> "Endereço inválido. Copie o IP do servidor no app do Tailscale, no formato 100.x.y.z."
            saved.isEmpty() ->
                "Preencha o IP do servidor (app do Tailscale, na lista de aparelhos). Sem ele, a volta do servidor " +
                    "só é testada com a tela apagada, e o teste interrompe a internet por alguns segundos."
            else ->
                "O Tailscale nunca desliga. Se o servidor cair, o DNS passa para o da Cloudflare, que bloqueia malware e " +
                    "pornografia. O servidor continua sendo testado, sem afetar a internet, e o DNS dele volta sozinho."
        },
    ) {
        lockCell()
        TextFieldCell(
            ip,
            { v ->
                ip = v.trim()
                if (ip != saved && (ip.isEmpty() || DnsProbe.isIp(ip))) {
                    update { it.copy(vpn = it.vpn.copy(serverIp = ip)) }
                }
            },
            "100.x.y.z", label = "IP do servidor", keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done,
        )
        Cell("Último teste", subtitle = detail, showDivider = false)
    }
}

private enum class TimeField { START, END }

/** Chip "Desbloqueado · 12:31 restantes" com a ação Bloquear ao lado. */
@Composable
private fun UnlockedChip(timeLeft: String, onLock: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.cell))
            .background(Bloqueio.colors.cell)
            .padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(Bloqueio.colors.success))
        Spacer(Modifier.width(10.dp))
        Text(
            "Desbloqueado · $timeLeft restantes", style = BloqueioType.callout, color = Bloqueio.colors.label,
            modifier = Modifier.weight(1f),
        )
        Box(Modifier.padding(6.dp)) {
            TintedButton("Bloquear", icon = Icons.Rounded.Lock, compact = true, onClick = onLock)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimePickerAlert(title: String, initialMinute: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    val state = rememberTimePickerState(initialHour = initialMinute / 60, initialMinute = initialMinute % 60, is24Hour = true)
    IosAlert(title = title, onDismiss = onDismiss, content = {
        TimePicker(
            state = state,
            colors = TimePickerDefaults.colors(
                clockDialColor = Bloqueio.colors.cellSecondary,
                selectorColor = Bloqueio.colors.accentFill,
                timeSelectorSelectedContainerColor = Bloqueio.colors.accentFill.copy(alpha = 0.18f),
                timeSelectorUnselectedContainerColor = Bloqueio.colors.cellSecondary,
                timeSelectorSelectedContentColor = Bloqueio.colors.label,
                timeSelectorUnselectedContentColor = Bloqueio.colors.label,
            ),
        )
    }) {
        TextButtonIos("Salvar") { onConfirm(state.hour * 60 + state.minute) }
        TextButtonIos("Cancelar", color = Bloqueio.colors.secondaryLabel, onClick = onDismiss)
    }
}
