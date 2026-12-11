package com.parental.shared

import com.parental.shared.core.error.ApiResult
import com.parental.shared.feature.bonds.data.remote.BondsApi
import com.parental.shared.core.network.CategoriesApi
import com.parental.shared.core.network.CategoryDto
import com.parental.shared.feature.activities.data.remote.ActivitiesApi
import com.parental.shared.feature.activities.domain.model.Actividad
import com.parental.shared.feature.activities.ui.ActividadesViewModel
import com.parental.shared.feature.bonds.domain.model.Vinculo
import com.parental.shared.feature.expenses.data.remote.ExpensesApi
import com.parental.shared.feature.expenses.domain.model.ExpenseStatus
import com.parental.shared.feature.expenses.domain.model.ExpenseSummaryCountsDto
import com.parental.shared.feature.expenses.domain.model.ExpenseSummaryDto
import com.parental.shared.feature.expenses.domain.model.PaginatedExpensesDto
import com.parental.shared.feature.expenses.ui.ExpensesViewModel
import com.parental.shared.feature.thirdparty.data.remote.ThirdPartiesApi
import com.parental.shared.feature.thirdparty.domain.model.ThirdPartyAccess
import com.parental.shared.feature.thirdparty.ui.ThirdPartiesViewModel
import io.ktor.client.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * S3 (admin-ux-overlays-and-state) · Registro de VMs de pestañas.
 *
 * Las reglas de retención que el usuario pidió —cambiar de pestaña NO destruye ni
 * refetcha— viven en [RetainedTabViewModels]: las reglas son
 *
 * 1. Misma identidad (bondId, userId) ⇒ la MISMA instancia, sin recrear ni refetch.
 * 2. Cambio de identidad ⇒ los VM de la identidad anterior quedan destruidos y el
 *    registro nunca los reutiliza (no hay referencia stale).
 * 3. Fin de sesión (destroyAll) ⇒ TODOS los retenidos destruidos, uno solo por VM.
 * 4. La pestaña nunca visitada no crea su VM ⇒ no hay refetch fantasma.
 *
 * La "destrucción" se observa por comportamiento: un VM destruido tiene su scope
 * cancelado, así que `loadAll()`/`loadExpenses()`/`load()` no vuelve a pedir nada a
 * la API (el contador del fake no crece). Los VM se crean con fakes sin red y un
 * `UnconfinedTestDispatcher` inyectado, como el resto de los tests de VM del repo.
 */
class RetainedTabViewModelsTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private companion object {
        val UNUSED_CLIENT = HttpClient { }
    }

    private class FakeActivitiesApi : ActivitiesApi(UNUSED_CLIENT) {
        var listCalls = 0
        override suspend fun listActividades(bondId: String): ApiResult<List<Actividad>> {
            listCalls++
            return ApiResult.Success(emptyList())
        }
    }

    private class FakeCategoriesApi : CategoriesApi(UNUSED_CLIENT) {
        override suspend fun getCategories(): ApiResult<List<CategoryDto>> =
            ApiResult.Success(emptyList())
    }

    private class FakeBondsApi : BondsApi(UNUSED_CLIENT) {
        override suspend fun getMyBonds(): ApiResult<List<Vinculo>> =
            ApiResult.Success(emptyList())
    }

    private class FakeExpensesApi : ExpensesApi(UNUSED_CLIENT, "http://unused") {
        var listCalls = 0
        override suspend fun listExpenses(
            token: String,
            bondId: String,
            limit: Int,
            offset: Int,
            status: ExpenseStatus?,
            categoryId: String?,
            from: String?,
            to: String?,
        ): ApiResult<PaginatedExpensesDto> {
            listCalls++
            return ApiResult.Success(PaginatedExpensesDto())
        }

        override suspend fun getSummary(token: String, bondId: String): ApiResult<ExpenseSummaryDto> =
            ApiResult.Success(
                ExpenseSummaryDto(
                    saldo = 0.0,
                    porPagar = 0.0,
                    porCobrar = 0.0,
                    counts = ExpenseSummaryCountsDto(pendientes = 0, aprobados = 0, pagados = 0, rechazados = 0),
                ),
            )
    }

    private class FakeThirdPartiesApi : ThirdPartiesApi(UNUSED_CLIENT, "http://unused") {
        var listCalls = 0
        override suspend fun listForBond(token: String, bondId: String): ApiResult<List<ThirdPartyAccess>> {
            listCalls++
            return ApiResult.Success(emptyList())
        }
    }

    private val activitiesApi = FakeActivitiesApi()
    private val expensesApi = FakeExpensesApi()
    private val thirdPartiesApi = FakeThirdPartiesApi()

    private var activitiesCreated = 0
    private var expensesCreated = 0
    private var thirdPartiesCreated = 0

    private fun holder() = RetainedTabViewModels(
        createActivities = { bondId, currentUserId, token ->
            activitiesCreated++
            ActividadesViewModel(
                activitiesApi = activitiesApi,
                categoriesApi = FakeCategoriesApi(),
                bondsApi = FakeBondsApi(),
                token = token,
                bondId = bondId,
                currentUserId = currentUserId,
                dispatcher = testDispatcher,
            )
        },
        createExpenses = { bondId, token ->
            expensesCreated++
            ExpensesViewModel(
                api = expensesApi,
                token = token,
                bondId = bondId,
                dispatcher = testDispatcher,
                categoriesApi = FakeCategoriesApi(),
            )
        },
        createThirdParties = { bondId, token ->
            thirdPartiesCreated++
            ThirdPartiesViewModel(
                api = thirdPartiesApi,
                token = token,
                bondId = bondId,
                dispatcher = testDispatcher,
            )
        },
    )

    // ── Regla 1 · misma identidad ⇒ misma instancia, sin refetch ──────────

    @Test
    fun mismaIdentidadDevuelveLaMismaInstanciaSinRefetch() {
        val holder = holder()
        val first = holder.activities("bond-1", "user-1", "token-1")
        val second = holder.activities("bond-1", "user-1", "token-1")

        assertSame(first, second)
        // La retención no refetcha: la única carga es la del init del VM.
        assertEquals(1, activitiesApi.listCalls)
        assertEquals(1, activitiesCreated)
    }

    @Test
    fun lasTresPestanasRetienenIndependientemente() {
        val holder = holder()
        val activities = holder.activities("bond-1", "user-1", "token-1")
        val expenses = holder.expenses("bond-1", "user-1", "token-1")
        val thirdParties = holder.thirdParties("bond-1", "user-1", "token-1")

        assertSame(activities, holder.activities("bond-1", "user-1", "token-1"))
        assertSame(expenses, holder.expenses("bond-1", "user-1", "token-1"))
        assertSame(thirdParties, holder.thirdParties("bond-1", "user-1", "token-1"))
        assertEquals(1, activitiesCreated)
        assertEquals(1, expensesCreated)
        assertEquals(1, thirdPartiesCreated)
    }

    // ── Regla 2 · cambio de identidad ⇒ destruye lo viejo, nada stale ─────

    @Test
    fun cambioDeIdentidadDestruyeElViejoYNoLoReutiliza() {
        val holder = holder()
        val old = holder.activities("bond-1", "user-1", "token-1")
        val callsAfterFirstLoad = activitiesApi.listCalls

        val new = holder.activities("bond-2", "user-1", "token-1")

        assertNotEquals(old, new)
        // La carga nueva pidió de nuevo; la instancia VIEJA quedó destruida: su
        // scope está cancelado y loadAll() ya no genera peticiones.
        assertTrue(activitiesApi.listCalls > callsAfterFirstLoad)
        val callsAfterNewLoad = activitiesApi.listCalls
        old.loadAll()
        assertEquals(callsAfterNewLoad, activitiesApi.listCalls)
    }

    @Test
    fun cambioDeIdentidadDestruyeTODOSLosVmsDeLaIdentidadAnterior() {
        val holder = holder()
        val oldExpenses = holder.expenses("bond-1", "user-1", "token-1")
        val oldThirdParties = holder.thirdParties("bond-1", "user-1", "token-1")

        // Sólo la pestaña activities se muestra con la identidad nueva...
        holder.activities("bond-2", "user-1", "token-1")

        // ...y aun así las otras dos de la identidad vieja quedaron destruidas.
        val expensesCalls = expensesApi.listCalls
        val thirdPartiesCalls = thirdPartiesApi.listCalls
        oldExpenses.loadExpenses()
        oldThirdParties.load()
        assertEquals(expensesCalls, expensesApi.listCalls)
        assertEquals(thirdPartiesCalls, thirdPartiesApi.listCalls)
    }

    // ── Regla 3 · fin de sesión ⇒ destroyAll destruye cada VM una sola vez ─

    @Test
    fun finDeSesionDestruyeTodosYRecreaNuevo() {
        val holder = holder()
        val activities = holder.activities("bond-1", "user-1", "token-1")
        val expenses = holder.expenses("bond-1", "user-1", "token-1")
        val thirdParties = holder.thirdParties("bond-1", "user-1", "token-1")

        holder.destroyAll()

        val nextActivities = holder.activities("bond-1", "user-1", "token-1")
        val nextExpenses = holder.expenses("bond-1", "user-1", "token-1")
        val nextThirdParties = holder.thirdParties("bond-1", "user-1", "token-1")

        assertNotEquals(activities, nextActivities)
        assertNotEquals(expenses, nextExpenses)
        assertNotEquals(thirdParties, nextThirdParties)
        // Ninguna referencia stale sobrevive: los tres viejos están destruidos.
        val activitiesCalls = activitiesApi.listCalls
        val expensesCalls = expensesApi.listCalls
        val thirdPartiesCalls = thirdPartiesApi.listCalls
        activities.loadAll()
        expenses.loadExpenses()
        thirdParties.load()
        assertEquals(activitiesCalls, activitiesApi.listCalls)
        assertEquals(expensesCalls, expensesApi.listCalls)
        assertEquals(thirdPartiesCalls, thirdPartiesApi.listCalls)
        assertEquals(2, activitiesCreated)
        assertEquals(2, expensesCreated)
        assertEquals(2, thirdPartiesCreated)
    }

    @Test
    fun destroyAllEsIdempotente() {
        val holder = holder()
        holder.activities("bond-1", "user-1", "token-1")

        holder.destroyAll()
        holder.destroyAll()

        assertEquals(1, activitiesCreated)
    }

    // ── Regla 4 · la pestaña no visitada no crea su VM ─────────────────────

    @Test
    fun laPestanaNuncaVisitadaNoCreaSuVm() {
        val holder = holder()
        holder.activities("bond-1", "user-1", "token-1")

        assertEquals(0, expensesCreated)
        assertEquals(0, thirdPartiesCreated)
        assertEquals(0, expensesApi.listCalls)
        assertEquals(0, thirdPartiesApi.listCalls)
    }
}
