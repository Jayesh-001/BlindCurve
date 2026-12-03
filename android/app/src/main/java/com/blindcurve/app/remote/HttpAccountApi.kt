package com.blindcurve.app.remote

import java.util.UUID
import org.json.JSONException
import org.json.JSONObject

internal class HttpAccountApi(private val http: BackendHttp) : AccountApi {
    override suspend fun register(email: String, displayName: String, password: String) {
        val body = JSONObject().put("email", email).put("displayName", displayName).put("password", password)
        val result = http.request("/auth/register", body = body.toString())
        if (result.status != 201) throw accountError(result)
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

private fun accountError(response: BackendResponse) = AccountException(
    when (response.status) {
        400 -> "Check the account details and try again."
        401 -> "The credentials or session were not accepted."
        403 -> "This account cannot perform that action."
        409 -> "The account could not be created with these details."
        429 -> "Too many attempts. Wait before trying again."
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
