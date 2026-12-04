package com.parental.shared.feature.activities.data.remote

import com.parental.shared.core.error.ApiResult
import com.parental.shared.core.network.safeApiCall
import com.parental.shared.feature.activities.domain.model.Actividad
import com.parental.shared.feature.activities.domain.model.ActividadDetalle
import com.parental.shared.feature.activities.domain.model.ActivityReasonRequest
import com.parental.shared.feature.activities.domain.model.AssignActivityResponse
import com.parental.shared.feature.activities.domain.model.CancelActivityResponse
import com.parental.shared.feature.activities.domain.model.CompleteActivityResponse
import com.parental.shared.feature.activities.domain.model.ConfirmAssignmentResponse
import com.parental.shared.feature.activities.domain.model.CreateActividadRequest
import com.parental.shared.feature.activities.domain.model.CreatedActividad
import com.parental.shared.feature.activities.domain.model.DeclineActivityResponse
import com.parental.shared.feature.activities.domain.model.DeleteActivityResponse
import com.parental.shared.feature.activities.domain.model.ReassignActivityResponse
import com.parental.shared.feature.activities.domain.model.RestoreActivityResponse
import com.parental.shared.feature.activities.domain.model.UndoDeclineResponse
import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

open class ActivitiesApi(
    private val client: HttpClient,
) {
    /**
     * GET /activities/bond/:bondId — lista de actividades del vínculo activo,
     * ordenadas scheduledStart → deadline → createdAt (nulls last).
     */
    open suspend fun listActividades(
        bondId: String,
    ): ApiResult<List<Actividad>> = safeApiCall {
        client.get("activities/bond/$bondId")
    }

    /**
     * GET /activities/:id — detalle completo de una actividad.
     */
    open suspend fun getActividad(id: String): ApiResult<ActividadDetalle> = safeApiCall {
        client.get("activities/$id")
    }

    /**
     * POST /activities/:id/confirm — confirma la asignación (flag-only,
     * idempotente). Sin cuerpo. Errores: mensaje del backend (message ?? error)
     * cuando responde JSON; si no, status.description.
     */
    open suspend fun confirmAssignment(
        id: String,
    ): ApiResult<ConfirmAssignmentResponse> = safeApiCall {
        client.post("activities/$id/confirm")
    }

    /**
     * POST /activities/:bondId/create — crea una actividad nueva.
     */
    open suspend fun createActividad(
        bondId: String,
        request: CreateActividadRequest,
    ): ApiResult<CreatedActividad> = safeApiCall {
        client.post("activities/$bondId/create") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }
    }

    /**
     * POST /activities/:id/complete — marca la actividad como completada.
     */
    open suspend fun completeActivity(
        id: String,
    ): ApiResult<CompleteActivityResponse> = safeApiCall {
        client.post("activities/$id/complete")
    }

    /**
     * Cuerpo de POST /activities/:id/assign y de POST /activities/:id/reassign (T21).
     *
     * Se construye CAMPO POR CAMPO: el cliente Ktor tiene `explicitNulls` activo, así
     * que una data class con `assignedTo = null` mandaría `"assignedTo": null` en vez
     * de omitir la clave. El backend rechaza cualquier propiedad que no declare, por
     * eso cuando no hay destino se envía `{}` y cuando hay destino se envía
     * `{ "assignedTo": "<userId>" }`.
     */
    internal fun assignBody(assignedTo: String?): JsonObject = buildJsonObject {
        assignedTo?.let { put("assignedTo", it) }
    }

    /**
     * POST /activities/:id/assign — "Asignar" (T21).
     */
    open suspend fun assignActivity(
        id: String,
        assignedTo: String?,
    ): ApiResult<AssignActivityResponse> = safeApiCall {
        client.post("activities/$id/assign") {
            contentType(ContentType.Application.Json)
            setBody(assignBody(assignedTo))
        }
    }

    /**
     * POST /activities/:id/reassign — "Reasignar" (T21).
     *
     * Misma disciplina de cuerpo que [assignActivity]: campo por campo, sin
     * `null` explícito, para que el backend no reciba propiedades que no declara.
     */
    open suspend fun reassignActivity(
        id: String,
        assignedTo: String?,
    ): ApiResult<ReassignActivityResponse> = safeApiCall {
        client.post("activities/$id/reassign") {
            contentType(ContentType.Application.Json)
            setBody(assignBody(assignedTo))
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Acciones de swipe (R7)
    //
    // Los cinco verbos son deliberadamente post-hoc: el backend responde 404 si
    // la fila no existe (borrada) y 403 si el rol no vale. En los cinco casos el
    // fallo NO es un error de red, así que el código 0 llega sólo para
    // excepciones de transporte — nunca para una respuesta HTTP.
    // ═══════════════════════════════════════════════════════════════════════

    /**
     * DELETE /activities/:id — "Eliminar" (A4 · borrado LÓGICO).
     *
     * El servidor pone `deleted_at` y nada más: no hay purga, ni retención de 30
     * días, ni cascada (ruling A4). La respuesta trae `deletedAt` para que la UI
     * pueda mostrar "Deshacer" durante la ventana de 5000 ms.
     */
    open suspend fun deleteActivity(
        id: String,
    ): ApiResult<DeleteActivityResponse> = safeApiCall {
        client.delete("activities/$id")
    }

    /**
     * POST /activities/:id/restore — deshace "Eliminar".
     *
     * La ventana de 5000 ms la posee el SERVIDOR (R2), que es el único reloj que
     * importa: el del móvil puede ir adelantado, y el del servidor no. Un 409 con
     * `ACTIVITY_UNDO_WINDOW_EXPIRED` significa que la fila sigue borrada y hay que
     * refetchear, no que se puede reintentar.
     */
    open suspend fun restoreActivity(
        id: String,
    ): ApiResult<RestoreActivityResponse> = safeApiCall {
        client.post("activities/$id/restore")
    }

    /**
     * POST /activities/:id/cancel — "Cancelar". A1 · el motivo es obligatorio y
     * lo valida el servidor (3–200) devolviendo 422 `VALIDATION_FAILED`.
     */
    open suspend fun cancelActivity(
        id: String,
        request: ActivityReasonRequest,
    ): ApiResult<CancelActivityResponse> = safeApiCall {
        client.post("activities/$id/cancel") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }
    }

    /**
     * POST /activities/:id/decline — "No asistir". A1 · motivo obligatorio.
     * Sólo el asignado (R3); el resto recibe 403.
     */
    open suspend fun declineActivity(
        id: String,
        request: ActivityReasonRequest,
    ): ApiResult<DeclineActivityResponse> = safeApiCall {
        client.post("activities/$id/decline") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }
    }

    /**
     * POST /activities/:id/undo-decline — "Cambié de opinión" (R6 · 5000 ms).
     *
     * El estado previo lo reconstruye el servidor desde `audit_log`, así que este
     * endpoint NO lleva cuerpo: mandar un `status` de vuelta sería permitir que el
     * cliente eligiera a qué estado retroceder.
     */
    open suspend fun undoDeclineActivity(
        id: String,
    ): ApiResult<UndoDeclineResponse> = safeApiCall {
        client.post("activities/$id/undo-decline")
    }

    // --- Attachments ---
    open suspend fun presignAttachment(
        activityId: String,
        req: com.parental.shared.feature.activities.domain.model.attachments.PresignAttachmentReq,
    ): ApiResult<com.parental.shared.feature.activities.domain.model.attachments.PresignAttachmentRes> = safeApiCall {
        client.post("activities/$activityId/attachments/presign") {
            contentType(ContentType.Application.Json)
            setBody(req)
        }
    }

    open suspend fun confirmAttachment(
        activityId: String,
        req: com.parental.shared.feature.activities.domain.model.attachments.ConfirmAttachmentReq,
    ): ApiResult<com.parental.shared.feature.activities.domain.model.attachments.ActivityAttachmentDto> = safeApiCall {
        client.post("activities/$activityId/attachments/confirm") {
            contentType(ContentType.Application.Json)
            setBody(req)
        }
    }

    open suspend fun listAttachments(
        activityId: String,
    ): ApiResult<List<com.parental.shared.feature.activities.domain.model.attachments.ActivityAttachmentDto>> = safeApiCall {
        client.get("activities/$activityId/attachments")
    }

    open suspend fun renameAttachment(
        activityId: String,
        attachmentId: String,
        req: com.parental.shared.feature.activities.domain.model.attachments.RenameAttachmentReq,
    ): ApiResult<com.parental.shared.feature.activities.domain.model.attachments.ActivityAttachmentDto> = safeApiCall {
        client.patch("activities/$activityId/attachments/$attachmentId") {
            contentType(ContentType.Application.Json)
            setBody(req)
        }
    }

    open suspend fun replaceAttachment(
        activityId: String,
        attachmentId: String,
        req: com.parental.shared.feature.activities.domain.model.attachments.ReplaceAttachmentReq,
    ): ApiResult<com.parental.shared.feature.activities.domain.model.attachments.ActivityAttachmentDto> = safeApiCall {
        client.post("activities/$activityId/attachments/$attachmentId/replace") {
            contentType(ContentType.Application.Json)
            setBody(req)
        }
    }

    open suspend fun deleteAttachment(
        activityId: String,
        attachmentId: String,
    ): ApiResult<Unit> = safeApiCall<Unit> {
        client.delete("activities/$activityId/attachments/$attachmentId")
    }
}
