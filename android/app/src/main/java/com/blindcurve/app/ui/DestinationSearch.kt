package com.blindcurve.app.ui

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.blindcurve.app.BuildConfig
import com.blindcurve.app.domain.GeoPoint
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.tasks.CancellationToken
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.gms.tasks.Task
import com.google.android.libraries.places.api.Places
import com.google.android.libraries.places.api.model.AutocompleteSessionToken
import com.google.android.libraries.places.api.model.Place
import com.google.android.libraries.places.api.net.FetchPlaceRequest
import com.google.android.libraries.places.api.net.FindAutocompletePredictionsRequest
import com.google.android.libraries.places.api.net.PlacesStatusCodes
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

private class PlacesSearch(context: Context) {
    private val client = Places.createClient(context.applicationContext)
    suspend fun suggest(query: String, token: AutocompleteSessionToken): List<Suggestion> =
        awaitPlaces { cancellation ->
            client.findAutocompletePredictions(FindAutocompletePredictionsRequest.builder()
                .setQuery(query).setSessionToken(token).setCancellationToken(cancellation).build())
        }.autocompletePredictions.map { Suggestion(it.placeId, it.getFullText(null).toString()) }

    suspend fun select(suggestion: Suggestion, token: AutocompleteSessionToken): Destination {
        val position = awaitPlaces { cancellation ->
            client.fetchPlace(FetchPlaceRequest.builder(suggestion.id, listOf(Place.Field.LOCATION))
                .setSessionToken(token).setCancellationToken(cancellation).build())
        }.place.location ?: throw RouteProblem("Destination coordinates are unavailable.")
        return Destination(suggestion.title, GeoPoint(position.latitude, position.longitude))
    }
}

private suspend fun <T> awaitPlaces(start: (CancellationToken) -> Task<T>): T =
    withTimeoutOrNull(6_000) {
        suspendCancellableCoroutine { continuation ->
            val source = CancellationTokenSource()
            continuation.invokeOnCancellation { source.cancel() }
            start(source.token)
                .addOnSuccessListener { continuation.resume(it) }
                .addOnFailureListener { continuation.resumeWithException(it) }
                .addOnCanceledListener { continuation.cancel() }
        }
    } ?: throw RouteProblem("Google Maps search timed out.")

private fun searchMessage(error: Exception): String = when {
    error is CancellationException -> throw error
    error is RouteProblem -> error.message.orEmpty()
    error is ApiException && error.statusCode == PlacesStatusCodes.OVER_QUERY_LIMIT ->
        "Google Maps search quota reached. Try again later."
    else -> "Google Maps search is unavailable."
}

@Composable
internal fun DestinationSearchScreen(available: Boolean, unavailable: String, selected: (Destination) -> Unit) {
    if (!available) {
        Text(unavailable, Modifier.padding(20.dp))
        return
    }
    val context = LocalContext.current.applicationContext
    val search = remember(context) {
        runCatching {
            val key = BuildConfig.BC_PLACES_API_KEY
            check(key != "BLINDCURVE_MAPS_DISABLED")
            if (!Places.isInitialized()) Places.initializeWithNewPlacesApiEnabled(context, key)
            PlacesSearch(context)
        }.getOrNull()
    }
    if (search == null) {
        Text("Google Maps destination search is unavailable in this build.", Modifier.padding(20.dp))
        return
    }
    var text by remember { mutableStateOf("") }
    var suggestions by remember { mutableStateOf(emptyList<Suggestion>()) }
    var status by remember { mutableStateOf("Enter at least 3 characters.") }
    var choice by remember { mutableStateOf<Suggestion?>(null) }
    val session = remember { DestinationSession { AutocompleteSessionToken.newInstance() } }
    LaunchedEffect(text, choice) {
        val selection = choice
        if (selection != null) {
            val token = session.finish()
            if (token == null) {
                choice = null
                return@LaunchedEffect
            }
            status = "Resolving destination…"
            try {
                val destination = search.select(selection, token)
                currentCoroutineContext().ensureActive()
                selected(destination)
            } catch (error: Exception) {
                status = searchMessage(error)
            }
            return@LaunchedEffect
        }
        val query = destinationQuery(text)
        if (query == null) {
            status = "Enter at least 3 characters."
            return@LaunchedEffect
        }
        status = "Searching…"
        try {
            val results = debouncedDestinationResults(query, { destinationQuery(text).takeIf { choice == null } }) {
                search.suggest(query, session.token())
            }
            if (results != null) {
                suggestions = results
                status = if (results.isEmpty()) "No destinations found." else ""
            }
        } catch (error: Exception) {
            status = searchMessage(error)
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Your search is sent to Google Maps.")
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it.take(120)
                suggestions = emptyList()
                if (text.isBlank()) session.finish()
            },
            enabled = choice == null,
            label = { Text("Destination") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().keepFocusedFieldVisible(),
        )
        if (status.isNotEmpty()) Text(status)
        GoogleMapsAttribution()
        if (choice == null) {
            suggestions.forEach { suggestion ->
                TextButton(onClick = { choice = suggestion; suggestions = emptyList() }) { Text(suggestion.title) }
            }
        } else {
            TextButton(onClick = { text = ""; choice = null; session.finish() }) { Text("Start a new search") }
        }
    }
}
