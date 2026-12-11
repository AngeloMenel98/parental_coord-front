package com.parental.shared.feature.admin.ui

import com.parental.shared.feature.admin.data.remote.AdminApi
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T2 · S2 — los errores del backend de Admin llegan por la cola de snackbar
 * (consumeSnackbar, como Expenses/Notifications/Activities) y NO por el banner
 * inline; la carga de vínculos expone su estado para que la pantalla muestre
 * skeleton mientras carga y EmptyHint sólo con lista cargada y vacía.
 *
 * Lo que compone (skeleton vs EmptyHint vs snackbar render) es comportamiento de
 * composición: se verifica por instrumentación, no acá. Acá se pinnea el estado
 * que alimenta esa composición.
 *
 * Nota de ejecución: el VM corre en su propio scope; la continuación de una
 * respuesta 200 vuelve por un dispatcher real (no el scheduler de runTest), así
 * que el test espera en tiempo real con `awaitUntil` — corta a los 5 s con el
 * estado completo en el mensaje, sin dormidas fijas.
 */
class AdminSnackbarAndSkeletonStateTest {

    private val usersJson = """
        [{"id":"u1","email":"ana@mail.com","systemRole":"user","isActive":true}]
    """.trimIndent()

    private fun errorBody(message: String) = """{"message":"$message"}"""

    private fun client(handler: (path: String, method: HttpMethod) -> Pair<String, HttpStatusCode>): HttpClient =
        HttpClient(
            MockEngine { request ->
                val (body, status) = handler(request.url.encodedPath, request.method)
                respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
            },
        ) {
            install(ContentNegotiation) { json() }
        }

    /** Todo el backend contesta 400 con `message`. */
    private fun errorEverywhere(message: String): AdminApi = AdminApi(
        client { _, _ -> errorBody(message) to HttpStatusCode.BadRequest },
    )

    private fun okEverywhere(): AdminApi = AdminApi(
        client { path, method ->
            when {
                path.endsWith("admin/bonds/health") -> "[]" to HttpStatusCode.OK
                path.endsWith("admin/users") && method == HttpMethod.Get -> usersJson to HttpStatusCode.OK
                path.endsWith("admin/bonds") -> "[]" to HttpStatusCode.OK
                else -> errorBody("nada debió pedir esto: $path") to HttpStatusCode.InternalServerError
            }
        },
    )

    private suspend fun awaitUntil(
        vm: AdminViewModel,
        description: String,
        timeoutMs: Long = 5_000,
        condition: (AdminUiState) -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition(vm.uiState.value)) {
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError(
                    "Condición no alcanzada en ${timeoutMs}ms: $description · estado=${vm.uiState.value}",
                )
            }
            withContext(Dispatchers.IO) { delay(10) }
        }
    }

    @Test
    fun a_list_load_failure_reaches_the_snackbar_queue_not_the_inline_banner() = runTest {
        val vm = AdminViewModel(
            errorEverywhere("El vínculo no existe"),
            token = "t",
            scope = backgroundScope,
        )
        runCurrent()
        awaitUntil(vm, "fallo de lista en la cola") { it.snackbarMessage == "El vínculo no existe" }

        assertNull(vm.uiState.value.error)

        vm.consumeSnackbar()
        assertNull(vm.uiState.value.snackbarMessage)
    }

    @Test
    fun bonds_start_in_loading_and_the_flag_lands_with_the_list() = runTest {
        val vm = AdminViewModel(okEverywhere(), token = "t", scope = backgroundScope)

        assertTrue(vm.uiState.value.isLoadingBonds, "al arrancar la lista de vínculos está cargando")

        runCurrent()
        awaitUntil(vm, "carga de vínculos terminada") { !it.isLoadingBonds }
        assertTrue(vm.uiState.value.bonds.isEmpty())
        assertNull(vm.uiState.value.snackbarMessage)
    }

    @Test
    fun wizard_validation_keeps_the_inline_error_not_the_snackbar() = runTest {
        val vm = AdminViewModel(errorEverywhere("El vínculo no existe"), token = "t", scope = backgroundScope)
        runCurrent()
        awaitUntil(vm, "fallo de lista en la cola") { it.snackbarMessage == "El vínculo no existe" }
        vm.consumeSnackbar()

        vm.nextBondWizardStep()

        assertEquals("Ponele un nombre al vínculo para seguir", vm.uiState.value.error)
        assertNull(vm.uiState.value.snackbarMessage)
    }

    @Test
    fun a_failed_user_toggle_surfaces_the_snackbar_and_keeps_the_row_value() = runTest {
        var patchCalls = 0
        val api = AdminApi(
            client { path, method ->
                when {
                    path.endsWith("admin/users") && method == HttpMethod.Get ->
                        usersJson to HttpStatusCode.OK
                    path.endsWith("admin/users/u1") && method == HttpMethod.Patch -> {
                        patchCalls++
                        errorBody("No podés activar esta cuenta") to HttpStatusCode.Forbidden
                    }
                    else -> "[]" to HttpStatusCode.OK
                }
            },
        )
        val vm = AdminViewModel(api, token = "t", scope = backgroundScope)
        runCurrent()
        awaitUntil(vm, "lista de usuarios cargada") { it.users.any { u -> u.id == "u1" } }
        vm.consumeSnackbar()

        val user = vm.uiState.value.users.single { it.id == "u1" }
        vm.toggleUserActive(user)
        runCurrent()
        awaitUntil(vm, "fallo del PATCH en la cola") { it.snackbarMessage == "No podés activar esta cuenta" }

        assertEquals(1, patchCalls)
        assertNull(vm.uiState.value.error)
        assertTrue(vm.uiState.value.users.single { it.id == "u1" }.isActive)
    }
}
