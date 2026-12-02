package com.example.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Dialog window is edge-to-edge ([decorFitsSystemWindows] = false). Content is padded
 * by [WindowInsets.safeDrawing] (status bar, navigation bar, IME and cutout) so
 * actions stay above the system bars and the keyboard.
 *
 * Place the dialog surface inside this frame without extra outer padding. Give a
 * scrollable body `Modifier.weight(1f, fill = false)` so it shrinks when the
 * IME appears; keep action buttons outside that scroll region.
 */
internal val PatientDialogProperties = DialogProperties(
    usePlatformDefaultWidth = false,
    decorFitsSystemWindows = false,
)

@Composable
internal fun PatientInsetDialogFrame(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = PatientDialogProperties,
    content: @Composable BoxScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismissRequest, properties = properties) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(16.dp),
            contentAlignment = Alignment.Center,
            content = content,
        )
    }
}
