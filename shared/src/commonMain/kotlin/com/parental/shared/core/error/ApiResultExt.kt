package com.parental.shared.core.error

/**
 * Extension functions for [ApiResult] to enable ergonomic chaining
 * of success/failure handlers (similar to Kotlin's Result<T> API).
 */
fun <T> ApiResult<T>.onSuccess(action: (T) -> Unit): ApiResult<T> {
    if (this is ApiResult.Success) action(data)
    return this
}

fun <T> ApiResult<T>.onFailure(action: (Throwable) -> Unit): ApiResult<T> {
    if (this is ApiResult.Error) {
        action(RuntimeException("HTTP ${code}: $message"))
    }
    return this
}

/**
 * Transforma el dato de un éxito y deja pasar el error tal cual (conservando
 * `code`, `message` y `errorCode`). Es el puente natural entre lo que devuelve
 * `safeApiCall` (el DTO) y lo que la capa de API expone (el valor de dominio),
 * de modo que la conversión de errores queda un solo lugar.
 */
inline fun <T, R> ApiResult<T>.map(transform: (T) -> R): ApiResult<R> = when (this) {
    is ApiResult.Success -> ApiResult.Success(transform(data))
    is ApiResult.Error -> this
}
