package com.parental.shared.feature.activities.data.remote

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
 * S6 · ActivitiesApi también viaja por `safeApiCall`: el `code` del backend
 * llega como `errorCode`, la lista de validación se une en un solo mensaje y
 * una excepción de transporte devuelve la copia local, no `e.message`.
 */
class ActivitiesApiErrorPassthroughTest {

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
    fun backend_message_and_code_reach_the_error() = runTest {
        val api = ActivitiesApi(
            client(
                HttpStatusCode.BadRequest,
                """{"message":"La actividad no pertenece al vínculo","code":"ACTIVITY_NOT_IN_BOND"}""",
            ),
        )
        val r = api.listActividades(bondId = "b1")
        assertIs<ApiResult.Error>(r)
        assertEquals(400, r.code)
        assertEquals("La actividad no pertenece al vínculo", r.message)
        assertEquals("ACTIVITY_NOT_IN_BOND", r.errorCode)
    }

    @Test
    fun backend_message_list_joins_lines() = runTest {
        val api = ActivitiesApi(
            client(
                HttpStatusCode.UnprocessableEntity,
                """{"message":["El motivo es obligatorio","El motivo debe tener al menos 3 caracteres"],"code":"VALIDATION_FAILED"}""",
            ),
        )
        val r = api.listActividades(bondId = "b1")
        assertIs<ApiResult.Error>(r)
        assertEquals(422, r.code)
        assertEquals("El motivo es obligatorio\nEl motivo debe tener al menos 3 caracteres", r.message)
        assertEquals("VALIDATION_FAILED", r.errorCode)
    }

    @Test
    fun network_exception_maps_to_the_local_copy_not_e_message() = runTest {
        val engine = MockEngine { throw IllegalStateException("socket closed") }
        val api = ActivitiesApi(HttpClient(engine))
        val r = api.listActividades(bondId = "b1")
        assertIs<ApiResult.Error>(r)
        assertEquals(0, r.code)
        assertEquals(NETWORK_ERROR_MESSAGE, r.message)
    }
}
