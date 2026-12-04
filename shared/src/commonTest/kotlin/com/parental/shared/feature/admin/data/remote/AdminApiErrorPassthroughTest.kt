package com.parental.shared.feature.admin.data.remote

import com.parental.shared.core.error.ApiResult
import com.parental.shared.core.network.NETWORK_ERROR_MESSAGE
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * S3 · AdminApi ya no inventa mensajes de error: lo que manda el backend
 * (`message` string o lista, fallback `error`, `code` como errorCode estable)
 * llega a la pantalla tal cual, porque las llamadas pasan por `safeApiCall`.
 */
class AdminApiErrorPassthroughTest {

    private fun errorClient(
        status: HttpStatusCode,
        body: String,
    ): HttpClient = HttpClient(
        MockEngine {
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        },
    ) {
        install(ContentNegotiation) { json() }
    }

    @Test
    fun backend_message_and_code_reach_the_error() = runTest {
        val api = AdminApi(
            errorClient(
                HttpStatusCode.BadRequest,
                """{"message":"El vínculo no existe","error":"Bad Request","code":"BOND_NOT_FOUND"}""",
            ),
        )
        val r = api.getBondTrend("b1")
        assertIs<ApiResult.Error>(r)
        assertEquals(400, r.code)
        assertEquals("El vínculo no existe", r.message)
        assertEquals("BOND_NOT_FOUND", r.errorCode)
    }

    @Test
    fun backend_message_list_joins_lines() = runTest {
        val api = AdminApi(
            errorClient(
                HttpStatusCode.BadRequest,
                """{"message":["El email es obligatorio","El email no es válido"]}""",
            ),
        )
        val r = api.listUsers()
        assertIs<ApiResult.Error>(r)
        assertEquals("El email es obligatorio\nEl email no es válido", r.message)
    }

    @Test
    fun network_exception_maps_to_the_local_copy_not_e_message() = runTest {
        val engine = MockEngine { throw IllegalStateException("socket closed") }
        val api = AdminApi(HttpClient(engine))
        val r = api.listUsers()
        assertIs<ApiResult.Error>(r)
        assertEquals(0, r.code)
        assertEquals(NETWORK_ERROR_MESSAGE, r.message)
    }

    @Test
    fun delete_child_204_returns_success_unit() = runTest {
        val api = AdminApi(errorClient(HttpStatusCode.NoContent, ""))
        val r = api.deleteChild("c1")
        assertIs<ApiResult.Success<Unit>>(r)
    }
}
