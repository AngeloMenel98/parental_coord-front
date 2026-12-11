package com.parental.shared.feature.activities.ui

import com.parental.shared.core.error.ApiResult
import com.parental.shared.core.network.CategoriesApi
import com.parental.shared.core.network.CategoryDto
import com.parental.shared.feature.activities.data.remote.ActivitiesApi
import com.parental.shared.feature.activities.domain.model.Actividad
import com.parental.shared.feature.bonds.data.remote.BondsApi
import com.parental.shared.feature.bonds.domain.model.Vinculo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * S4 · pull-to-refresh de la agenda.
 *
 * Mismas reglas que el idioma de `NotificationsScreen` (S8):
 *  · el pull con contenido en pantalla pinta `isRefreshing`, no vuelve al skeleton;
 *  · el pull durante una carga en vuelo NO dispara un segundo fetch;
 *  · el error del refresh va al MISMO canal (`listError`) que la carga inicial.
 *
 * Los fakes replican los de `ActivitiesViewModelRealtimeTest` (gate para mantener
 * una petición EN VUELO y contador de llamadas).
 */
class ActivitiesViewModelRefreshTest {
    private val token = "t-1"
    private val bondId = "b-1"
    private val userId = "u-self"

    private class FakeActivitiesApi : ActivitiesApi(UNUSED_CLIENT) {
        var listCalls = 0
        /** Cerrado = la petición queda EN VUELO, para observar estados intermedios. */
        var gate: CompletableDeferred<Unit>? = null
        var listResult: ApiResult<List<Actividad>> = ApiResult.Success(emptyList())

        override suspend fun listActividades(bondId: String): ApiResult<List<Actividad>> {
            listCalls++
            gate?.await()
            return listResult
        }
    }

    /** Contenido de agenda para las pruebas del pull: sin filas el idioma S8 baja al
     *  skeleton por diseño (igual que NotificationsScreen con la bandeja vacía). */
    private fun unaActividad(id: String) = Actividad(
        id = id,
        title = "Reunión",
        type = "event",
        status = "assigned",
        categoryId = "cat-1",
        criticality = "medium",
    )

    private class FakeCategoriesApi : CategoriesApi(UNUSED_CLIENT) {
        override suspend fun getCategories(): ApiResult<List<CategoryDto>> =
            ApiResult.Success(emptyList())
    }

    private class FakeBondsApi : BondsApi(UNUSED_CLIENT) {
        override suspend fun getMyBonds(): ApiResult<List<Vinculo>> =
            ApiResult.Success(
                listOf(
                    Vinculo(
                        id = "b-1",
                        title = "Familia",
                        agreementType = "custody",
                        members = emptyList(),
                        children = emptyList(),
                    ),
                ),
            )
    }

    private val viewModels = mutableListOf<ActividadesViewModel>()

    @AfterTest
    fun tearDown() {
        viewModels.forEach { it.destroy() }
        viewModels.clear()
    }

    private fun buildVm(api: FakeActivitiesApi): ActividadesViewModel {
        val vm = ActividadesViewModel(
            activitiesApi = api,
            categoriesApi = FakeCategoriesApi(),
            bondsApi = FakeBondsApi(),
            token = token,
            bondId = bondId,
            currentUserId = userId,
            dispatcher = UnconfinedTestDispatcher(),
        )
        viewModels += vm
        return vm
    }

    /** Guard del pull: en vuelo ⇒ el gesto no duplica el fetch ni rearma recargas. */
    @Test
    fun `refresh durante una carga en vuelo no dispara un segundo fetch`() = runTest {
        val api = FakeActivitiesApi().apply { gate = CompletableDeferred() }
        val vm = buildVm(api)

        assertEquals(1, api.listCalls, "la carga inicial corre en init")
        vm.refresh()

        assertEquals(1, api.listCalls, "S4: un pull durante la carga no duplica el fetch")

        api.gate?.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, api.listCalls, "el guard no rearma recargas pendientes")
        assertFalse(vm.uiState.value.isLoading)
    }

    /**
     * Con contenido ya en pantalla el pull muestra `isRefreshing` (el spinner del
     * PullToRefreshBox) y NO vuelve al skeleton — idioma de NotificationsScreen.
     */
    @Test
    fun `refresh con contenido muestra isRefreshing y no vuelve al skeleton`() = runTest {
        val api = FakeActivitiesApi().apply {
            listResult = ApiResult.Success(listOf(unaActividad("a-1")))
        }
        val vm = buildVm(api)
        assertEquals(1, api.listCalls)
        assertFalse(vm.uiState.value.isLoading)

        api.gate = CompletableDeferred()
        api.listResult = ApiResult.Success(listOf(unaActividad("a-1")))
        vm.refresh()

        assertTrue(vm.uiState.value.isRefreshing, "el pull pinta el spinner, no el skeleton")
        assertFalse(vm.uiState.value.isLoading)

        api.gate?.complete(Unit)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isRefreshing)
        assertEquals(2, api.listCalls)
    }

    /**
     * El error de un refresh fallido viaja por el MISMO canal (`listError`) que el
     * de la carga inicial, y no deja el spinner colgado.
     */
    @Test
    fun `el error del refresh va al mismo canal listError`() = runTest {
        val api = FakeActivitiesApi().apply { listResult = ApiResult.Error(500, "sin conexión") }
        val vm = buildVm(api)
        assertEquals("sin conexión", vm.uiState.value.listError, "canal de la carga inicial")

        api.listResult = ApiResult.Error(500, "otra vez")
        api.gate = CompletableDeferred()
        vm.refresh()
        assertNull(vm.uiState.value.listError, "el refresh arranca limpiando el error anterior")

        api.gate?.complete(Unit)
        advanceUntilIdle()

        assertEquals("otra vez", vm.uiState.value.listError, "mismo canal que la carga inicial")
        assertFalse(vm.uiState.value.isRefreshing)
        assertFalse(vm.uiState.value.isLoading)
    }

    private companion object {
        val UNUSED_CLIENT = io.ktor.client.HttpClient { }
    }
}
