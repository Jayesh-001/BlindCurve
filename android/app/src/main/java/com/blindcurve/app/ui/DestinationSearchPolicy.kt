package com.blindcurve.app.ui

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

internal const val SEARCH_DELAY_MILLIS = 450L
internal fun destinationQuery(text: String): String? =
    text.trim().takeIf { it.length in 3..120 && it.none(Char::isISOControl) }

internal class DestinationSession<T>(private val create: () -> T) {
    private var active: T? = null
    fun token(): T = active ?: create().also { active = it }
    fun finish(): T? = active.also { active = null }
}

internal data class Suggestion(val id: String, val title: String)

internal suspend fun <T> debouncedDestinationResults(
    query: String,
    currentQuery: () -> String?,
    debounceMillis: Long = SEARCH_DELAY_MILLIS,
    request: suspend () -> T,
): T? {
    delay(debounceMillis)
    if (currentQuery() != query) return null
    val result = request()
    currentCoroutineContext().ensureActive()
    return result.takeIf { currentQuery() == query }
}
