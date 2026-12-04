package com.parental.shared.feature.expenses.data.remote

import com.parental.shared.core.error.ApiResult
import com.parental.shared.feature.activities.domain.model.attachments.ConfirmAttachmentReq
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
 * S6 · ExpensesApi también viaja por `safeApiCall`: el `code` del backend llega
 * como `errorCode`, y los endpoints `Unit` (confirmar), adjunto, convertir, borrar)
 * ignoran el cuerpo de un 200 sin romper la deserialización.
 */
class ExpensesApiErrorPassthroughTest {

    private fun client(status: HttpStatusCode, body: String): HttpClient = HttpClient(
        MockEngine {
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        },
    ) {
        install(ContentNegotiation) { json() }
    }

    @Test
    fun `backend message and code reach the error`() = runTest {
        val api = ExpensesApi(
            client(
                HttpStatusCode.Forbidden,
                """{"message":"No podés aprobar un gasto ajeno","code":"EXPENSE_NOT_YOURS"}""",
            ),
            "http://unused",
        )
        val r = api.approveExpense(token = "t", id = "e1")
        assertIs<ApiResult.Error>(r)
        assertEquals(403, r.code)
        assertEquals("No podés aprobar un gasto ajeno", r.message)
        assertEquals("EXPENSE_NOT_YOURS", r.errorCode)
    }

    @Test
    fun `unit endpoints ignore the 200 body`() = runTest {
        val api = ExpensesApi(
            client(HttpStatusCode.OK, """{"id":"a1","status":"confirmed"}"""),
            "http://unused",
        )
        val r = api.confirmExpenseAttachment(
            token = "t",
            expenseId = "e1",
            request = ConfirmAttachmentReq(path = "a/b.pdf", fileName = "b.pdf", mimeType = "application/pdf", sizeBytes = 10),
        )
        assertIs<ApiResult.Success<Unit>>(r)
    }
}
