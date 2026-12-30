package com.xart.sh.manager.core

/** Small sealed result type used across the data / shad layers. */
sealed interface AppResult<out T> {
    data class Ok<T>(val value: T) : AppResult<T>
    data class Err(val message: String, val code: String? = null) : AppResult<Nothing>
}

fun <T> AppResult<T>.orNull(): T? = (this as? AppResult.Ok)?.value

inline fun <T, R> AppResult<T>.map(transform: (T) -> R): AppResult<R> = when (this) {
    is AppResult.Ok -> AppResult.Ok(transform(value))
    is AppResult.Err -> this
}
