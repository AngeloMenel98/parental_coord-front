package com.parental.shared.core.network

import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.request.bearerAuth
import io.ktor.util.AttributeKey
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode

class SessionAuthConfig {
    /** Token vigente; se consulta en cada request (no se cachea). */
    var tokenProvider: () -> String? = { null }

    /** Se invoca cuando un request autenticado recibe 401 (token vencido o revocado). */
    var onUnauthorized: () -> Unit = {}

    /**
     * T5 · el rescate ANTES del logout: intenta rotar la sesión con el refresh
     * token persistido. `true` = el par (access, refresh) quedó renovado y el
     * request puede repetirse; `false`/handler no seteado = 401 terminal y corre
     * [onUnauthorized] como siempre. El cliente de refresh lo arma quien compone
     * el HttpClient (NetworkModule), así que el plugin no depende de AuthApi ni Koin.
     */
    var onUnauthorizedRecoverable: suspend () -> Boolean = { false }
}

/**
 * Agrega `Authorization: Bearer <token>` a cada request a partir de la sesión,
 * y en un 401 intenta UN refresh silencioso antes de rendir la sesión.
 *
 * Se usa en lugar del plugin `Auth` de Ktor porque su BearerAuthProvider cachea
 * el token tras la primera carga (habría que invalidarlo en cada login/logout).
 *
 * El retry va en `on(Send)` — el hook documentado para "inspeccionar la respuesta
 * e iniciar requests adicionales" (redirects, retry, auth): `onResponse` solo
 * permite inspeccionar, no devolver otra respuesta.
 */
val SessionAuth = createClientPlugin("SessionAuth", ::SessionAuthConfig) {
    val tokenProvider = pluginConfig.tokenProvider
    val onUnauthorized = pluginConfig.onUnauthorized
    val onUnauthorizedRecoverable = pluginConfig.onUnauthorizedRecoverable

    on(Send) { request ->
        if (request.headers[HttpHeaders.Authorization] == null) {
            tokenProvider()?.let { request.bearerAuth(it) }
        }
        val original = proceed(request)

        // Solo requests que llevaban token: un 401 del login (credenciales
        // incorrectas) no debe cerrar la sesión ni consumir un refresh.
        if (
            original.response.status == HttpStatusCode.Unauthorized &&
            request.headers[HttpHeaders.Authorization] != null
        ) {
            if (onUnauthorizedRecoverable()) {
                // El tokenProvider devuelve el access NUEVO ya persistido por el
                // handler; rotamos el header y repetimos la request UNA sola vez.
                // El retry NO vuelve a pasar por este hook su mismo: la segunda
                // respuesta se evalúa acá directamente.
                request.headers.remove(HttpHeaders.Authorization)
                tokenProvider()?.let { request.bearerAuth(it) }
                val retried = proceed(request)
                if (retried.response.status == HttpStatusCode.Unauthorized) {
                    // El refresh no salvará la sesión (refresh invalidado por
                    // rotación, cuenta desactivada): logout terminal.
                    onUnauthorized()
                }
                retried
            } else {
                // Refresh perdido o no configurado: igual que siempre — logout.
                onUnauthorized()
                original
            }
        } else {
            original
        }
    }
}
