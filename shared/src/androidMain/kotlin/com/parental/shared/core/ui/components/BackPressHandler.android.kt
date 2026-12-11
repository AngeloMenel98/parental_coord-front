package com.parental.shared.core.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable

/** actual Android: delega en `BackHandler` de activity-compose (ya declarada en androidMain). */
@Composable
public actual fun BackPressHandler(enabled: Boolean, onBack: () -> Unit) {
    BackHandler(enabled = enabled, onBack = onBack)
}
