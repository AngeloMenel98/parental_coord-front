package com.parental.shared.core.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.LazyListState

/**
 * S5 · la fila de paginación COMPARTIDA, con trigger por fin de scroll.
 *
 * Hasta ahora `NotificationsScreen` y `ExpensesScreen` tenían cada una su
 * `LoadMoreRow` privado con el mismo cuerpo (botón tap "Cargar más"). S5 pide
 * un trigger por scroll-end vía UN solo componente; el tap queda como fallback
 * accesible (el botón sigue ahí, ahora con la autogestión encima).
 *
 * El contrato:
 *  · [LoadMoreRow] es el ÚLTIMO item del `LazyColumn` (así viven hoy ambas
 *    pantallas, gated por `canLoadMore`);
 *  · el VM ya tiene guard de re-entrada (`isLoading || isLoadingMore ||
 *    !canLoadMore → return`): el trigger decide, no coalescea;
 *  · el disparo es UNA llamada por visibilidad: [shouldAutoLoadMore] exige
 *    fila al alcance Y sin carga en vuelo, y [LaunchedEffect] re-evalúa cuando
 *    cualquiera de las dos señales cambia — incluida la vuelta de
 *    `isLoadingMore` a false, que re-arma el encadenado de páginas.
 */

/**
 * ¿La fila load-more ya está al alcance del scroll?
 *
 * [lastVisibleIndex] es el último índice con info de layout (`null` = el
 * `LazyListState` aún no layoutó — primera composición, lista vacía). La fila
 * es el ÚLTIMO item, así que su índice es `totalItemsCount - 1`.
 */
fun isLoadMoreRowVisible(
    lastVisibleIndex: Int?,
    totalItemsCount: Int,
): Boolean {
    // Sin layout todavía no hay nada que disparar: un fetch ahí sería fantasma.
    if (lastVisibleIndex == null) return false
    if (totalItemsCount <= 0) return false
    return lastVisibleIndex >= totalItemsCount - 1
}

/**
 * Decisión del disparo: fila al alcance del scroll Y sin carga en vuelo.
 * `isLoading` aglutina `isLoadingMore` (y `isLoading` inicial si quien llama
 * lo necesita): el trigger no le pide trabajo redundante al guard del VM.
 */
fun shouldAutoLoadMore(
    rowAtListEnd: Boolean,
    isLoading: Boolean,
): Boolean = rowAtListEnd && !isLoading

@Composable
fun LoadMoreRow(
    isLoading: Boolean,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState? = null,
) {
    // Trigger por scroll-end: sólo con `listState` (los llamadores que pasan el
    // estado del `LazyColumn` obtienen la autogestión; el tap sigue funcionando).
    if (listState != null) {
        val lastVisibleIndex by remember(listState) {
            derivedStateOf {
                listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            }
        }
        val totalItemsCount by remember(listState) {
            derivedStateOf { listState.layoutInfo.totalItemsCount }
        }
        LaunchedEffect(lastVisibleIndex, totalItemsCount, isLoading) {
            if (shouldAutoLoadMore(
                    rowAtListEnd = isLoadMoreRowVisible(lastVisibleIndex, totalItemsCount),
                    isLoading = isLoading,
                )
            ) {
                onLoadMore()
            }
        }
    }

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        if (isLoading) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp))
        } else {
            TextButton(onClick = onLoadMore) {
                Text("Cargar más")
            }
        }
    }
}
