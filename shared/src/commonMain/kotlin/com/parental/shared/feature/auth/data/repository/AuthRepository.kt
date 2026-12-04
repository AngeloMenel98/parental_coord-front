package com.parental.shared.feature.auth.data.repository

import com.parental.shared.core.error.ApiResult
import com.parental.shared.feature.auth.data.remote.AuthApi
import com.parental.shared.feature.auth.domain.model.AuthResponse
import com.parental.shared.feature.auth.domain.model.User
import com.parental.shared.feature.auth.domain.repository.IAuthRepository
import com.parental.shared.feature.session.data.SessionManager

class AuthRepository(
    private val authApi: AuthApi,
    private val sessionManager: SessionManager,
) : IAuthRepository {
    private var cachedToken: String? = null
    private var cachedUser: User? = null

    override val isLoggedIn: Boolean get() = cachedToken != null
    override val token: String? get() = cachedToken
    override val currentUser: User? get() = cachedUser

    override suspend fun login(email: String, password: String): Result<AuthResponse> {
        return when (val result = authApi.login(email, password)) {
            is ApiResult.Success -> {
                cachedToken = result.data.access_token
                cachedUser = result.data.user
                result.data.refresh_token?.let { sessionManager.updateRefreshToken(it) }
                Result.success(result.data)
            }
            is ApiResult.Error -> {
                Result.failure(Exception(result.message))
            }
        }
    }

    override suspend fun register(
        email: String,
        password: String,
        firstName: String,
        lastName: String,
    ): Result<AuthResponse> {
        return when (val result = authApi.register(email, password, firstName, lastName)) {
            is ApiResult.Success -> {
                cachedToken = result.data.access_token
                result.data.refresh_token?.let { sessionManager.updateRefreshToken(it) }
                Result.success(result.data)
            }
            is ApiResult.Error -> {
                Result.failure(Exception(result.message))
            }
        }
    }

    override suspend fun getProfile(): Result<User> {
        if (cachedToken == null) return Result.failure(Exception("Not authenticated"))
        // El token lo agrega el plugin SessionAuth del HttpClient.
        return when (val result = authApi.me()) {
            is ApiResult.Success -> Result.success(result.data)
            is ApiResult.Error -> Result.failure(Exception(result.message))
        }
    }

    /**
     * El token sale de [cachedToken] y, en el éxito, se reemplaza por el que devolvió el
     * back: el cambio emite un token nuevo a propósito (el anterior llevaba la claim
     * `mustChangePassword` en `true`), así que quedarse con el viejo dejaría al usuario
     * bloqueado en la primera ruta autenticada.
     */
    override suspend fun changePassword(
        currentPassword: String,
        newPassword: String,
    ): Result<AuthResponse> {
        val token = cachedToken ?: return Result.failure(Exception("Not authenticated"))
        // Token-free (PR #5): la autorización viaja por el interceptor del HttpClient único,
        // no por parámetro; `token` arriba sólo define que hay sesión.
        return when (val result = authApi.changePassword(currentPassword, newPassword)) {
            is ApiResult.Success -> {
                cachedToken = result.data.access_token
                cachedUser = result.data.user
                // S5: el back revocó los refresh viejos; el que viaja en esta
                // respuesta es el único válido — reemplazar, no acumular.
                sessionManager.updateRefreshToken(result.data.refresh_token)
                Result.success(result.data)
            }
            is ApiResult.Error -> Result.failure(Exception(result.message))
        }
    }

    override fun logout() {
        cachedToken = null
        cachedUser = null
    }
}
