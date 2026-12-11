package com.parental.shared.core.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondOk
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.isSuccess
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T5 de `odd/tasks/refresh-token.md` (repo back) — el lado cliente:
 * el 401 de un access vencido intenta UN refresh silencioso y repite el request;
 * si el refresh falla se dispara el logout de siempre. El refresh handler es un
 * callback inyectado (el cliente de refresh lo arma quien compone el HttpClient),
 * así que el plugin no depende de AuthApi ni de Koin.
 */
class SilentRefreshTest {

    private fun client(
        vararg responses: MockResult,
        refreshSucceeds: Boolean,
        refreshFailsOnSecondCall: Boolean = false,
        log: MutableList<String>,
    ): HttpClient = HttpClient(
        MockEngine { request ->
            val path = request.url.encodedPath
            val index = log.count { it.startsWith("req:") }
            val next = responses.getOrNull(index)
                ?: error("unexpected extra request #$index: $path")
            log.add("req:$path")
            when (next) {
                MockResult.UNAUTHORIZED -> respond(
                    """{"statusCode":401,"message":"jwt expired"}""",
                    HttpStatusCode.Unauthorized,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                else -> respondOk("""{"ok":true}""")
            }
        },
    ) {
        install(SessionAuth) {
            tokenProvider = { "access-vencido" }
            onUnauthorized = { log.add("logout") }
            onUnauthorizedRecoverable = {
                log.add("refresh")
                if (refreshFailsOnSecondCall && log.count { it == "refresh" } > 1) {
                    // Modelo realista: tras la primera rotación, el refresh usado
                    // queda invalidado en el server → la 2ª llamada falla.
                    false
                } else {
                    refreshSucceeds
                }
            }
        }
    }

    private enum class MockResult { UNAUTHORIZED, OK }

    @Test
    fun `401 tries one refresh and retries the request on success`() = runTest {
        val log = mutableListOf<String>()
        val c = client(
            MockResult.UNAUTHORIZED,
            MockResult.OK,
            refreshSucceeds = true,
            log = log,
        )

        val r = c.get("activities/bond/b1")

        assertTrue(r.status.isSuccess(), "second request should succeed, got ${r.status}; log=$log")
        assertEquals(
            listOf("req:/activities/bond/b1", "refresh", "req:/activities/bond/b1"),
            log,
        )
        assertFalse("logout" in log)
    }

    @Test
    fun `401 with a failing refresh flows to the regular logout`() = runTest {
        val log = mutableListOf<String>()
        val c = client(
            MockResult.UNAUTHORIZED,
            refreshSucceeds = false,
            log = log,
        )

        c.get("activities/bond/b1")

        assertEquals(
            listOf("req:/activities/bond/b1", "refresh", "logout"),
            log,
        )
    }

    @Test
    fun `no second refresh loop when the retried request is 401 again`() = runTest {
        val log = mutableListOf<String>()
        val c = client(
            MockResult.UNAUTHORIZED,
            MockResult.UNAUTHORIZED,
            refreshSucceeds = true,
            refreshFailsOnSecondCall = true,
            log = log,
        )

        c.get("activities/bond/b1")

        // Un solo refresh: el segundo 401 (ya post-refresh) no re-intenta.
        assertEquals(1, log.count { it == "refresh" }, "log=$log")
        assertTrue("logout" in log, "logout expected after terminal 401; log=$log")
    }
}
