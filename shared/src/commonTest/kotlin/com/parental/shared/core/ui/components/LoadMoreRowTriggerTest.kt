package com.parental.shared.core.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * S5 · las dos reglas LÓGICAS del trigger de paginación por scroll — el resto del
 * componente (`LoadMoreRow`) es pintado: este repo no tiene infraestructura de UI
 * (`createComposeRule`, `androidTest`), igual que `AppTopBar`.
 *
 * El contrato del composable: la fila es el ÚLTIMO item del `LazyColumn` (así viven
 * hoy las dos pantallas), y el VM tiene guard de re-entrada — el trigger sólo
 * decide, no coalescea.
 */
class LoadMoreRowTriggerTest {

    // ── isLoadMoreRowVisible · la fila es visible al final del scroll ──────

    @Test
    fun `sin layout (null) no hay fila visible`() {
        // La primera composición corre antes del primer layout: `totalItemsCount`
        // y `visibleItemsInfo` aún están vacíos. Un disparo ahí sería un fetch fantasma.
        assertFalse(isLoadMoreRowVisible(lastVisibleIndex = null, totalItemsCount = 0))
    }

    @Test
    fun `lista vacia no dispara`() {
        assertFalse(isLoadMoreRowVisible(lastVisibleIndex = 0, totalItemsCount = 0))
    }

    @Test
    fun `fila no alcanzada no dispara`() {
        // 8 items (0..7): la fila load-more es el índice 7; si el último visible es 5,
        // el usuario no llegó al final.
        assertFalse(isLoadMoreRowVisible(lastVisibleIndex = 5, totalItemsCount = 8))
    }

    @Test
    fun `fila al alcance del scroll dispara`() {
        assertTrue(isLoadMoreRowVisible(lastVisibleIndex = 7, totalItemsCount = 8))
    }

    @Test
    fun `mas alla del final tambien dispara`() {
        // Defensive: un layout con la fila parcialmente entrada cuenta.
        assertTrue(isLoadMoreRowVisible(lastVisibleIndex = 9, totalItemsCount = 8))
    }

    // ── shouldAutoLoadMore · decidir el disparo ────────────────────────────

    @Test
    fun `no dispara si la fila no esta visible`() {
        assertFalse(shouldAutoLoadMore(rowAtListEnd = false, isLoading = false))
    }

    @Test
    fun `no dispara mientras hay una carga en vuelo`() {
        // El guard del VM ya coalescea; la regla pura no le pide trabajo redundante.
        assertFalse(shouldAutoLoadMore(rowAtListEnd = true, isLoading = true))
    }

    @Test
    fun `dispara con la fila visible y sin carga en vuelo`() {
        assertTrue(shouldAutoLoadMore(rowAtListEnd = true, isLoading = false))
    }

    // ── la señal compuesta que consume el composable ───────────────────────

    @Test
    fun `la combinacion de ambas reglas da el disparo final`() {
        // Nada visible + sin carga = no.
        assertEquals(
            shouldAutoLoadMore(
                isLoadMoreRowVisible(lastVisibleIndex = 2, totalItemsCount = 9),
                isLoading = false,
            ),
            false,
        )
        // Fin de scroll + sin carga = sí.
        assertEquals(
            shouldAutoLoadMore(
                isLoadMoreRowVisible(lastVisibleIndex = 8, totalItemsCount = 9),
                isLoading = false,
            ),
            true,
        )
    }
}
