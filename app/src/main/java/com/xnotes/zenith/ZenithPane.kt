package com.xnotes.zenith

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor

/**
 * The Zenith side-panel tab. Fully offline: it reads and writes the on-device
 * [ZenithStore] and never touches the network. The neighbouring xnotes palette is
 * supplied so the tab matches the rest of the app.
 */
@Composable
fun ZenithPane(sidebarOpen: Boolean = true, onShowSidebar: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = LocalPalette.current
    val store = remember(context) { ZenithStore(context) }
    Column(Modifier.fillMaxSize().background(palette.bg.toComposeColor())) {
        ZenithScreen(store, scope, sidebarOpen, onShowSidebar)
    }
}
