package com.parental.shared.core.network

import com.parental.shared.core.error.ApiResult
import com.parental.shared.core.error.onFailure
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * S7 · el timeout de red (el caso clásico de prod: el backend existe pero tarda)
 * recibe su propia copia en español — no la genérica de "no se pudo conectar" —
 * y `onFailure` no antepone "HTTP 0:" cuando no hubo respuesta HTTP.
 */
class TimeoutAndErrorCopyTest {

    private fun slowClient(): HttpClient = HttpClient(
        MockEngine {
            // El engine tarda más que el timeout instalado: Ktor lo convierte en
            // HttpTimeoutException dentro del pipeline, igual que en prod.
            delay(200)
            respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        },
    ) {
        install(HttpTimeout) { requestTimeoutMillis = 50 }
        install(ContentNegotiation) { json() }
    }

    @Test
    fun `timeout maps to the dedicated copy with code 0`() = runTest {
        val r = safeApiCall<String> { slowClient().get("auth/login") }
        assertIs<ApiResult.Error>(r)
        assertEquals(0, r.code)
        assertEquals(TIMEOUT_ERROR_MESSAGE, r.message)
    }

    @Test
    fun `onFailure does not prefix HTTP 0 when there is no http response`() {
        var shown: String? = null
        ApiResult.Error(0, TIMEOUT_ERROR_MESSAGE).onFailure { shown = it.message }
        // El usuario ve el mensaje limpio, no "HTTP 0: ...".
        assertEquals(TIMEOUT_ERROR_MESSAGE, shown)
    }

    @Test
    fun `onFailure keeps the prefix for real http errors`() {
        var shown: String? = null
        ApiResult.Error(401, "Credenciales inválidas").onFailure { shown = it.message }
        assertEquals("HTTP 401: Credenciales inválidas", shown)
    }
}
