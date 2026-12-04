package com.blindcurve.app.remote

import java.util.UUID
import org.json.JSONException
import org.json.JSONObject

internal class HttpAccountApi(private val http: BackendHttp) : AccountApi {
    override suspend fun register(email: String, displayName: String, password: String) {
        val body = JSONObject().put("email", email).put("displayName", displayName).put("password", password)
        val result = http.request("/auth/register", body = body.toString())
        if (result.status != 201) throw registrationError(result)
        parseProfile(result.body)
    }

    override suspend fun login(email: String, password: String): TokenPair {
        val body = JSONObject().put("email", email).put("password", password)
        return decodeTokens(http.request("/auth/login", body = body.toString()))
    }

    override suspend fun refresh(token: String): TokenPair =
        decodeTokens(http.request("/auth/refresh", body = refreshBody(token)))

    override suspend fun logout(token: String): Boolean =
        http.request("/auth/logout", body = refreshBody(token)).status == 204

    override suspend fun profile(access: String): AccountProfile =
        decodeAccountProfile(http.request("/users/me", bearer = access))

    override suspend fun request(path: String, access: String, body: String?, maxBytes: Int): BackendResponse =
        http.request(path, access, body, maxBytes)

    override suspend fun revokeBench(scope: String, access: String) {
        http.request("/mqtt/bench/scopes/$scope", access, delete = true)
    }

    private fun refreshBody(token: String) = JSONObject().put("refreshToken", token).toString()

    private fun decodeTokens(result: BackendResponse): TokenPair {
        if (result.status != 200) throw accountError(result)
        return decode {
            val json = JSONObject(result.body)
            val access = json.get("accessToken") as String
            val refresh = json.get("refreshToken") as String
            val lifetime = json.get("expiresInSeconds") as Number
            require((json.get("tokenType") as String).equals("Bearer", ignoreCase = true))
            require(lifetime.toDouble() in 1.0..300.0 && access.matches(ACCESS_TOKEN) && refresh.matches(REFRESH_TOKEN))
            TokenPair(access, refresh)
        }
    }

    private companion object {
        val ACCESS_TOKEN = Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")
    }
}

internal val REFRESH_TOKEN = Regex("[A-Za-z0-9_-]{43}")

internal fun decodeAccountProfile(response: BackendResponse): AccountProfile {
    if (response.status != 200) throw accountError(response)
    return parseProfile(response.body)
}

internal fun parseProfile(body: String): AccountProfile = decode {
    val json = JSONObject(body)
    val id = json.get("id") as String
    val email = json.get("email") as String
    val displayName = json.get("displayName") as String
    val role = json.get("role") as String
    require(UUID.fromString(id).toString() == id && email.length in 1..254 && displayName.length in 1..160)
    require(role in setOf("USER", "MODERATOR", "ADMIN"))
    AccountProfile(id, email, displayName, role)
}

private const val EMAIL_HELP = "Enter a valid email address (up to 254 characters)."
private const val NAME_HELP = "Enter a display name (1 to 80 characters)."
internal const val REGISTRATION_PASSWORD_HELP = "Use at least 12 characters and at most 72 UTF-8 bytes for the password."

internal fun registrationValidation(email: String, name: String, password: String): String? {
    val address = email.trim()
    val separator = address.lastIndexOf('@')
    return when {
        address.length > 254 || separator <= 0 || separator == address.lastIndex -> EMAIL_HELP
        name.trim().length !in 1..80 -> NAME_HELP
        password.isBlank() || password.codePointCount(0, password.length) < 12 ||
            password.toByteArray(Charsets.UTF_8).size > 72 -> REGISTRATION_PASSWORD_HELP
        else -> null
    }
}

internal fun registrationError(response: BackendResponse): AccountException {
    if (response.status != 400) return accountError(response)
    val detail = try { JSONObject(response.body).optString("detail") } catch (_: JSONException) { "" }
    val message = when (detail) {
        EMAIL_HELP, NAME_HELP, REGISTRATION_PASSWORD_HELP -> detail
        else -> "Check the email, display name and password requirements, then try again."
    }
    return AccountException(message, response.status)
}

private fun accountError(response: BackendResponse) = AccountException(
    when (response.status) {
        400 -> "Check the account details and try again."
        401 -> "The credentials or session were not accepted."
        403 -> "This account cannot perform that action."
        409 -> "Could not create the account. Check your details or try signing in."
        429 -> response.retryAfterSeconds?.let { "Too many attempts. Try again in $it seconds." }
            ?: "Too many attempts. Wait before trying again."
        else -> "The backend is unavailable. Try again later."
    },
    response.status,
)

private inline fun <T> decode(block: () -> T): T = try {
    block()
} catch (_: JSONException) {
    throw AccountException("The backend returned an invalid response.")
} catch (_: IllegalArgumentException) {
    throw AccountException("The backend returned an invalid response.")
} catch (_: ClassCastException) {
    throw AccountException("The backend returned an invalid response.")
}
