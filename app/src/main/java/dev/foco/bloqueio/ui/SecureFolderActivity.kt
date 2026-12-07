package dev.foco.bloqueio.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.foco.bloqueio.service.GuardService
import dev.foco.bloqueio.ui.components.MessageBanner
import dev.foco.bloqueio.ui.screens.SecureFolderScreen
import dev.foco.bloqueio.ui.theme.Bloqueio
import dev.foco.bloqueio.ui.theme.BloqueioTheme
import dev.foco.bloqueio.ui.theme.LocalBottomBarInset

/**
 * Atalho "Pasta segura" na tela inicial: abre só a pasta, como uma pasta do launcher, sem passar
 * pelo app inteiro. Tarefa própria, para não trazer junto a aba que estava aberta no Bloqueio.
 */
class SecureFolderActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        GuardService.start(this)
        setContent {
            BloqueioTheme {
                val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(Bloqueio.colors.background)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                ) {
                    Box(Modifier.statusBarsPadding()) { MessageBanner() }
                    CompositionLocalProvider(LocalBottomBarInset provides navBottom + 16.dp) {
                        Box(Modifier.weight(1f)) { SecureFolderScreen() }
                    }
                }
            }
        }
    }
}
