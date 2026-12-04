package com.parental.shared.feature.home.data.remote

import com.parental.shared.core.error.ApiResult
import com.parental.shared.core.network.NETWORK_ERROR_MESSAGE
import com.parental.shared.core.network.CategoriesApi
import com.parental.shared.core.network.CategoryDto
import com.parental.shared.feature.activities.data.remote.ActivitiesApi
import com.parental.shared.feature.bonds.data.remote.BondsApi
import com.parental.shared.feature.bonds.domain.model.Vinculo
import com.parental.shared.feature.expenses.data.remote.ExpensesApi
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * S4 · las secciones del Home degradan por su cuenta y, cuando algo falla, el
 * cliente dice exactamente lo que mandó el backend o usa la copia local uniforme:
 * nada de `e.message`.
 */
class HomeApiPartialErrorTest {

    private companion object {
        val UNUSED_CLIENT = HttpClient { }
    }

    private class FakeCategoriesApi : CategoriesApi(UNUSED_CLIENT) {
        override suspend fun getCategories(): ApiResult<List<CategoryDto>> =
            ApiResult.Success(emptyList())
    }

    private class FakeBondsApi(throwError: Throwable? = null) : BondsApi(UNUSED_CLIENT) {
        private val thrown = throwError
        override suspend fun getMyBonds(): ApiResult<List<Vinculo>> {
            thrown?.let { throw it }
            return ApiResult.Success(emptyList())
        }
    }

    @Test
    fun `compliance reports the backend message and code`() = runTest {
        val complianceClient = HttpClient(
            MockEngine {
                respond(
                    """{"message":"Sin permisos sobre el vínculo","code":"BOND_FORBIDDEN"}""",
                    HttpStatusCode.BadRequest,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
            },
        ) {
            install(ContentNegotiation) { json() }
        }

        val api = HomeApi(
            bondsApi = FakeBondsApi(),
            activitiesApi = ActivitiesApi(UNUSED_CLIENT),
            expensesApi = ExpensesApi(UNUSED_CLIENT, "http://unused"),
            categoriesApi = FakeCategoriesApi(),
            complianceClient = complianceClient,
            tokenProvider = { "token" },
        )

        val r = api.getCompliance("b1")
        assertIs<ApiResult.Error>(r)
        assertEquals(400, r.code)
        assertEquals("Sin permisos sobre el vínculo", r.message)
        assertEquals("BOND_FORBIDDEN", r.errorCode)
    }

    @Test
    fun `summary composable failure uses the local copy not e message`() = runTest {
        val api = HomeApi(
            bondsApi = FakeBondsApi(throwError = IllegalStateException("boom")),
            activitiesApi = ActivitiesApi(UNUSED_CLIENT),
            expensesApi = ExpensesApi(UNUSED_CLIENT, "http://unused"),
            categoriesApi = FakeCategoriesApi(),
            complianceClient = UNUSED_CLIENT,
            tokenProvider = { null },
        )

        val r = api.getHomeSummary()
        assertIs<ApiResult.Error>(r)
        assertEquals(0, r.code)
        assertEquals(NETWORK_ERROR_MESSAGE, r.message)
    }
}
