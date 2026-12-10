package com.parental.shared.core.ui.components

import androidx.compose.runtime.Composable

/**
 * actual iOS: no-op. iOS no tiene botón/gesto «back» del sistema que cierre la app
 * desde una pantalla; el volver vive en los botones «‹» de cada pantalla. El actual
 * existe para que los call sites en commonMain compilen sin conocer la plataforma.
 */
@Composable
public actual fun BackPressHandler(enabled: Boolean, onBack: () -> Unit) {
    // no-op
}
