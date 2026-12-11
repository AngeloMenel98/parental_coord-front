package com.parental.shared.core.ui.components

import androidx.compose.runtime.Composable

/**
 * S1 · intercepta el botón/gesto «back» del sistema mientras el composable está en
 * la composición y lo redirige a [onBack], para que las pantallas completas de la
 * app (p. ej. los overlays del Admin: wizard de vínculo, PDF, detalle de reporte)
 * vuelvan adentro de la app en vez de cerrarla.
 *
 * expect/actual: en Android envuelve `androidx.activity.compose.BackHandler`
 * (activity-compose ya es dependencia de `androidMain` en `shared/build.gradle.kts`);
 * en iOS no hay botón back del sistema, así que el actual es un no-op y los botones
 * «‹» en pantalla siguen siendo la única forma de volver. Cualquier overlay futuro
 * llama a esto en commonMain, sin depender de APIs de Android.
 *
 * [enabled] en `false` desactiva la intercepción (el back hace lo de siempre).
 */
@Composable
public expect fun BackPressHandler(enabled: Boolean = true, onBack: () -> Unit)
