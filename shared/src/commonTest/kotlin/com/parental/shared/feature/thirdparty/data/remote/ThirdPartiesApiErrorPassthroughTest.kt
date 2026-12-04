package com.parental.shared.feature.thirdparty.data.remote

import com.parental.shared.core.error.ApiResult
import com.parental.shared.core.network.NETWORK_ERROR_MESSAGE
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
 * S6 · ThirdPartiesApi también viaja por `safeApiCall`: ni siquiera el grant
 * propio (que antes devolvía `status.description` sin mirar el cuerpo) inventa
 * texto; el `code` del backend llega como `errorCode` y una excepción de
 * transporte devuelve la copia local, no `e.message`.
 */
class ThirdPartiesApiErrorPassthroughTest {

    private fun client(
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
    fun grant_error_message_and_code_reach_the_error() = runTest {
        val api = ThirdPartiesApi(
            client(
                HttpStatusCode.BadRequest,
                """{"message":"El acceso ya no está vigente","code":"GRANT_NOT_ACTIVE"}""",
            ),
            baseUrl = "http://unused",
        )
        val r = api.getMyGrant(token = "t")
        assertIs<ApiResult.Error>(r)
        assertEquals(400, r.code)
        assertEquals("El acceso ya no está vigente", r.message)
        assertEquals("GRANT_NOT_ACTIVE", r.errorCode)
    }

    @Test
    fun network_exception_maps_to_the_local_copy_not_e_message() = runTest {
        val engine = MockEngine { throw IllegalStateException("socket closed") }
        val api = ThirdPartiesApi(HttpClient(engine), baseUrl = "http://unused")
        val r = api.getMyGrant(token = "t")
        assertIs<ApiResult.Error>(r)
        assertEquals(0, r.code)
        assertEquals(NETWORK_ERROR_MESSAGE, r.message)
    }
}
