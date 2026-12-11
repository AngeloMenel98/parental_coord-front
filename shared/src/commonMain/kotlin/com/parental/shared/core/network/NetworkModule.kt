package com.parental.shared.core.network

import com.parental.shared.core.error.ApiResult
import com.parental.shared.feature.auth.data.remote.authRefresh
import com.parental.shared.feature.session.data.SessionManager
import com.parental.shared.platform.Platform
import io.ktor.client.HttpClient
import org.koin.core.qualifier.named
import org.koin.dsl.module

/**
 * Infraestructura de red compartida: un único [HttpClient] para toda la app.
 * El token se toma de [SessionManager] en cada request; un 401 dispara el logout.
 */
val networkModule = module {
    /**
     * Cliente "pelado" para el refresh: SIN instalar SessionAuth sobre sí mismo
     * (no es un access el que autoriza la rotación) y con su propio motor, para
     * que un timeout del refresh no comparta el estado de la sesión con el
     * cliente principal.
     */
    single<HttpClient>(named("refreshClient")) {
        createHttpClient(
            engine = Platform.createHttpEngine(),
            baseUrl = Platform.baseUrl,
            isDebug = Platform.isDebug,
            tokenProvider = { null },
            onUnauthorized = {},
            // Sin handler: este cliente no auto-refresh (evita una cascada si el
            // propio back respondiera 401 a un refresh — sólo con sesión corrupta).
        )
    }

    single<HttpClient> {
        val sessionManager = get<SessionManager>()
        val refreshClient = get<HttpClient>(named("refreshClient"))
        createHttpClient(
            engine = Platform.createHttpEngine(),
            baseUrl = Platform.baseUrl,
            isDebug = Platform.isDebug,
            tokenProvider = { sessionManager.token },
            onUnauthorized = sessionManager::notifySessionExpired,
            refreshTokenHandler = {
                val refreshToken = sessionManager.refreshToken
                    ?: return@createHttpClient false // nada guardado: logout normal
                when (val r = authRefresh(refreshClient, refreshToken)) {
                    is ApiResult.Success -> {
                        // S3/rotación: el back marca el refresh usado como rotated
                        // y entrega otro; persistir el par nuevo ANTES de repetir
                        // el request para que el tokenProvider ya devuelva lo nuevo.
                        sessionManager.updateToken(r.data.access_token)
                        sessionManager.updateRefreshToken(r.data.refresh_token)
                        true
                    }
                    is ApiResult.Error -> {
                        // REFRESH_INVALID/EXPIRED: la sesión no se puede salvar.
                        // REFRESH_EXPIRED es el hint explícito de re-login.
                        false
                    }
                }
            },
        )
    }
    single { CategoriesApi(get()) }
}
