package com.parental.shared.core.network

import co.touchlab.kermit.Logger
import com.parental.shared.core.error.ApiResult
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.ktor.serialization.ContentConvertException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.SocketTimeoutException
import kotlin.coroutines.cancellation.CancellationException

const val NETWORK_ERROR_MESSAGE = "No se pudo conectar con el servidor. Revisá tu conexión e intentá de nuevo."
const val UNEXPECTED_RESPONSE_MESSAGE = "El servidor devolvió una respuesta inesperada."

/**
 * Timeout: el servidor existe pero no respondió a tiempo (el caso clásico de prod
 * con un back lento). Es una falla DISTINTA de "no hay red": mentirle al usuario
 * con la copia genérica lo manda a revisar su conexión cuando el problema es el
 * otro extremo. code 0: no hay status HTTP que reportar.
 */
const val TIMEOUT_ERROR_MESSAGE = "El servidor está tardando demasiado en responder. Probá de nuevo en unos segundos."

@PublishedApi
internal val apiLogger = Logger.withTag("Api")

/**
 * Único punto de manejo de errores de red:
 * - 2xx → [ApiResult.Success] con el body deserializado.
 * - no 2xx → [ApiResult.Error] con el mensaje del backend (`message` / `error`).
 * - excepción → [ApiResult.Error] con código 0 y un mensaje apto para el usuario;
 *   el detalle técnico (URL, causa) va solo al log.
 * La cancelación de corrutinas se relanza para no romper la concurrencia estructurada.
 */
suspend inline fun <reified T> safeApiCall(request: () -> HttpResponse): ApiResult<T> {
    return try {
        val response = request()
        if (response.status.isSuccess()) {
            ApiResult.Success(response.body<T>())
        } else {
            response.toApiError()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: ContentConvertException) {
        apiLogger.e(e) { "Could not parse response" }
        ApiResult.Error(0, UNEXPECTED_RESPONSE_MESSAGE)
    } catch (e: SerializationException) {
        apiLogger.e(e) { "Could not parse response" }
        ApiResult.Error(0, UNEXPECTED_RESPONSE_MESSAGE)
    } catch (e: SocketTimeoutException) {
        apiLogger.e(e) { "Request timed out" }
        ApiResult.Error(0, TIMEOUT_ERROR_MESSAGE)
    } catch (e: HttpRequestTimeoutException) {
        apiLogger.e(e) { "Request timed out" }
        ApiResult.Error(0, TIMEOUT_ERROR_MESSAGE)
    } catch (e: Exception) {
        apiLogger.e(e) { "Request failed" }
        ApiResult.Error(0, NETWORK_ERROR_MESSAGE)
    }
}

/**
 * Único mapeo de una respuesta no-2xx a [ApiResult.Error]: un solo parseo del body
 * (el canal de red no se puede re-leer), mensaje formato NestJS (`message` string
 * o lista, fallback `error`, luego la descripción del status) y `code` del backend
 * como `errorCode` estable (R8); `null` cuando el endpoint no lo manda.
 */
@PublishedApi
internal suspend fun HttpResponse.toApiError(): ApiResult.Error {
    val json = parseErrorBody()
    val message = json.errorMessage()
        ?: status.description.trim().ifEmpty { "HTTP ${status.value}" }
    return ApiResult.Error(status.value, message, json.errorCode())
}

private suspend fun HttpResponse.parseErrorBody(): JsonObject? {
    return try {
        ApiJson.parseToJsonElement(bodyAsText()) as? JsonObject
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}

private fun JsonObject?.errorMessage(): String? = when (val raw = this?.get("message")) {
    is JsonPrimitive -> raw.contentOrNull
    is JsonArray -> raw.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        .joinToString("\n")
        .ifBlank { null }
    else -> null
} ?: (this?.get("error") as? JsonPrimitive)?.contentOrNull

private fun JsonObject?.errorCode(): String? =
    (this?.get("code") as? JsonPrimitive)?.contentOrNull

/**
 * Mensaje de error del body (formato NestJS): `message` puede ser string o lista
 * de strings de validación; si no, `error`. Si el body no es JSON, la descripción
 * del status HTTP. Reutiliza el parseo único de [toApiError]; llamar una sola vez
 * por respuesta.
 */
@PublishedApi
internal suspend fun HttpResponse.errorMessage(): String = toApiError().message
