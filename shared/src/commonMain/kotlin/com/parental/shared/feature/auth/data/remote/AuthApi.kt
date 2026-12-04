package com.parental.shared.feature.auth.data.remote

import com.parental.shared.core.error.ApiResult
import com.parental.shared.core.network.safeApiCall
import com.parental.shared.feature.auth.domain.model.ChangePasswordRequest
import com.parental.shared.feature.auth.domain.model.AuthResponse
import com.parental.shared.feature.auth.domain.model.LoginRequest
import com.parental.shared.feature.auth.domain.model.RegisterRequest
import com.parental.shared.feature.auth.domain.model.User
import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.serialization.Serializable

class AuthApi(
    private val client: HttpClient,
) {
    suspend fun login(email: String, password: String): ApiResult<AuthResponse> = safeApiCall {
        client.post("auth/login") {
            contentType(ContentType.Application.Json)
            setBody(LoginRequest(email, password))
        }
    }

    suspend fun register(
        email: String,
        password: String,
        firstName: String,
        lastName: String,
    ): ApiResult<AuthResponse> = safeApiCall {
        client.post("auth/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterRequest(email, password, firstName, lastName))
        }
    }

    /** GET /auth/me — usuario del token de la sesión actual. */
    suspend fun me(): ApiResult<User> = safeApiCall {
        client.get("auth/me")
    }

    /**
     * POST /auth/change-password — cambia la password provisoria del primer login.
     *
     * Un fallo NO es una etiqueta de status: 401 significa "la provisoria está mal" (el
     * back no distingue ese caso de un login inválido) y 400 "la nueva no cumple la
     * política". safeApiCall lee el `message` del body; sin mensaje cae al label del
     * status, que nunca queda vacío.
     */
    suspend fun changePassword(
        currentPassword: String,
        newPassword: String,
    ): ApiResult<AuthResponse> = safeApiCall {
        client.post("auth/change-password") {
            contentType(ContentType.Application.Json)
            setBody(ChangePasswordRequest(currentPassword, newPassword))
        }
    }
}

/**
 * T5 · `POST /auth/refresh` — rota la sesión con el refresh token persistido.
 *
 * SIN bearer: la ruta se llama justamente cuando el access venció, y el back no
 * la exige (spec S4 del side back). `clearAuth = false` evita que la llamada
 * herede el header de sesión vieja si algún plugin lo añadió.
 */
suspend fun authRefresh(client: HttpClient, refreshToken: String): ApiResult<AuthResponse> =
    safeApiCall {
        client.post("auth/refresh") {
            contentType(ContentType.Application.Json)
            setBody(RefreshRequest(refreshToken))
        }
    }

@Serializable
internal data class RefreshRequest(val refreshToken: String)
