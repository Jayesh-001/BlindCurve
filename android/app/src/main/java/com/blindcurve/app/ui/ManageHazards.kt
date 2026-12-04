package com.blindcurve.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.remote.AccountException
import com.blindcurve.app.remote.BackendResponse
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

internal enum class HazardDisplayStatus(val label: String) {
    PENDING("Pending"), DRAFT("Draft"), PUBLISHED("Published"), REJECTED("Rejected"),
    WITHDRAWN("Withdrawn"), EXPIRED("Expired")
}

internal enum class HazardListSource(val label: String) { ALL("All sources"), COMMUNITY("Community"), ADMIN("Admin") }

internal val ModerationReport.displayStatus: HazardDisplayStatus
    get() = when (status) {
        ReviewStatus.REJECTED -> HazardDisplayStatus.REJECTED
        ReviewStatus.WITHDRAWN -> HazardDisplayStatus.WITHDRAWN
        else -> HazardDisplayStatus.PENDING
    }

internal data class HazardPage<T>(
    val rows: List<T> = emptyList(), val hasNext: Boolean = false, val issue: String? = null,
    val accessDenied: Boolean = false,
)

internal suspend fun <T> loadHazardPage(
    previous: HazardPage<T>, request: suspend () -> BackendResponse, decode: (JSONObject) -> T,
): HazardPage<T> {
    val response = try {
        request()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: AccountException) {
        if (failure.status == 401 || failure.status == 403) return HazardPage(
            issue = "Administrator sign-in required (HTTP ${failure.status}).", accessDenied = true,
        )
        return previous.copy(issue = "Account request failed.")
    } catch (_: Exception) {
        return previous.copy(issue = "Connection or response transfer failed.")
    }
    if (response.status == 401 || response.status == 403) return HazardPage(
        issue = "Administrator sign-in required (HTTP ${response.status}).", accessDenied = true,
    )
    if (response.status != 200) return previous.copy(issue = when (response.status) {
        404 -> "Endpoint unavailable (HTTP 404). Check the backend revision."
        in 500..599 -> "Server failed (HTTP ${response.status})."
        else -> "Request failed (HTTP ${response.status})."
    })
    return try {
        val body = JSONArray(response.body)
        require(body.length() <= ADMIN_PIN_PAGE)
        val rows = List(body.length()) { runCatching { decode(body.getJSONObject(it)) }.getOrNull() }.filterNotNull()
        HazardPage(rows, body.length() == ADMIN_PIN_PAGE,
            if (rows.size == body.length()) null else "Some records could not be decoded.")
    } catch (_: Exception) {
        previous.copy(issue = "The server response could not be decoded.")
    }
}

internal data class HazardSelection(val reportId: String? = null, val pinId: String? = null)

internal data class HazardEditor(
    val id: String = UUID.randomUUID().toString(),
    val revision: AdminPin? = null,
    val draft: InformationalDraft = InformationalDraft(),
    val temporary: Boolean = true,
    val independentlyConfirmed: Boolean = false,
    val createdAt: String = Instant.now().toString(),
) {
    val point get() = independentPoint(draft.latitude, draft.longitude)
    val linked get() = revision?.linkedReport != null
    val persistable get() = !temporary && (linked || independentlyConfirmed)
    fun move(point: GeoPoint) = if (revision != null) this else copy(
        draft = draft.copy(latitude = point.latitude.toString(), longitude = point.longitude.toString(),
            source = "", evidence = ""), temporary = true, independentlyConfirmed = false,
    )
    fun independentEntry() = copy(draft = draft.copy(latitude = "", longitude = "", source = "", evidence = ""),
        temporary = false, independentlyConfirmed = false)
}

internal fun editorFor(pin: AdminPin) = HazardEditor(pin.id, pin, pin.draft, false, true, pin.createdAt)

@Composable
internal fun HazardExpiry(current: String, change: (String) -> Unit, enabled: Boolean) {
    val expiry = current.takeIf { it.isNotBlank() }?.let(::localReportTime) ?: "Seven days from creation"
    Text("Expiry · $expiry")
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (days in listOf(1L, 7L, 30L)) TextButton(
            onClick = { change(Instant.now().plus(days, ChronoUnit.DAYS).toString()) }, enabled = enabled,
        ) { Text("$days days") }
    }
}

@Composable
internal fun HazardPinForm(
    editor: HazardEditor, change: (HazardEditor) -> Unit, preview: (GeoPoint) -> Unit,
    busy: Boolean, save: () -> Unit, publish: () -> Unit, withdraw: () -> Unit, keepPreview: () -> Unit,
) {
    val pin = editor.revision
    val draft = editor.draft
    val editable = !busy && pin?.state != "WITHDRAWN"
    var advanced by remember(editor.id) { mutableStateOf(false) }
    Text(if (pin == null) "Add hazard" else "${draft.category.label} · ${pin.status(Instant.now()).label}",
        style = MaterialTheme.typography.titleMedium)
    Text(when {
        editor.linked -> "Location and category come from the private community report."
        editor.temporary -> "Map coordinates are temporary. Tap or hold the map to move the pin."
        else -> "Enter coordinates from independent evidence."
    })
    if (editor.temporary) TextButton(onClick = { change(editor.independentEntry()) }, enabled = editable) {
        Text("Enter independent coordinates")
    }
    OutlinedTextField(draft.latitude, {
        change(editor.copy(draft = draft.copy(latitude = it.take(30)), independentlyConfirmed = false))
    }, modifier = Modifier.fillMaxWidth(), label = { Text("Latitude") }, enabled = editable && !editor.linked, singleLine = true)
    OutlinedTextField(draft.longitude, {
        change(editor.copy(draft = draft.copy(longitude = it.take(30)), independentlyConfirmed = false))
    }, modifier = Modifier.fillMaxWidth(), label = { Text("Longitude") }, enabled = editable && !editor.linked, singleLine = true)
    TextButton(onClick = { editor.point?.let(preview) }, enabled = editor.point != null) { Text("Focus selected location") }
    HazardFilter(draft.category.label, InformationalCategory.entries, { it.label }, enabled = editable && !editor.linked) {
        change(editor.copy(draft = draft.copy(category = it)))
    }
    OutlinedTextField(draft.description, { change(editor.copy(draft = draft.copy(description = it.take(500)))) },
        modifier = Modifier.fillMaxWidth(), label = { Text("Description") }, enabled = editable)
    HazardExpiry(draft.expiry, { change(editor.copy(draft = draft.copy(expiry = it))) }, editable)
    if (!editor.temporary && !editor.linked) {
        TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Hide provenance" else "Provenance and evidence") }
        if (advanced) {
            OutlinedTextField(draft.source, {
                change(editor.copy(draft = draft.copy(source = it.take(250)), independentlyConfirmed = false))
            }, modifier = Modifier.fillMaxWidth(), label = { Text("Source (private)") }, enabled = editable)
            OutlinedTextField(draft.evidence, {
                change(editor.copy(draft = draft.copy(evidence = it.take(1000)), independentlyConfirmed = false))
            }, modifier = Modifier.fillMaxWidth(), label = { Text("Evidence (private)") }, enabled = editable)
            Row {
                Checkbox(editor.independentlyConfirmed, { change(editor.copy(independentlyConfirmed = it)) }, enabled = editable)
                Text("I verified the coordinates and evidence independently.", Modifier.padding(top = 10.dp))
            }
        }
    }
    if (editor.temporary) Button(onClick = keepPreview, enabled = editable && editor.point != null) { Text("Keep demo preview") }
    else {
        Button(onClick = save, enabled = editable) { Text("Save draft") }
        if (pin?.state == "DRAFT") Button(onClick = publish, enabled = editable && pin.draft == draft && editor.persistable) {
            Text("Publish draft")
        }
        if (pin != null && editable) TextButton(onClick = withdraw) { Text("Withdraw") }
        if (pin?.state == "PUBLISHED") Text("Saving edits returns this pin to draft.")
    }
}

@Composable
internal fun <T> HazardFilter(label: String, options: List<T>, title: (T) -> String, enabled: Boolean = true, select: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, enabled = enabled) { Text(label) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for (option in options) DropdownMenuItem(text = { Text(title(option)) }, onClick = {
                expanded = false
                select(option)
            })
        }
    }
}
