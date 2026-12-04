package com.blindcurve.app.remote

import android.content.Context
import androidx.work.WorkManager
import com.blindcurve.app.BuildConfig
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONException
import org.json.JSONObject

internal enum class BackendStatus(val label: String) {
    UNCONFIGURED("Backend not configured"), CHECKING("Checking backend"),
    ONLINE("Backend available"), UNAVAILABLE("Backend unavailable"),
    TRUST_INVALID("Invalid LAN trust configuration. Rebuild with the current certificate."),
    TLS_FAILED("Backend TLS failed. Check the laptop address, certificate and device date."),
}

internal class BackendRuntime private constructor(
    context: Context,
    endpoint: String,
    private val lanTrust: Result<BackendLanTrust?>,
) {
    val lanHost = LanEndpoints.fromHttps(endpoint)?.host?.takeIf {
        BuildConfig.DEBUG && lanTrust.getOrNull() != null
    }
    private val trustInvalid = lanTrust.isFailure || (lanTrust.getOrNull() != null && lanHost == null)
    val http = BackendHttp(if (trustInvalid) "" else endpoint, BuildConfig.DEBUG, lanTrust.getOrNull())
    val account = AccountSession(HttpAccountApi(http), KeystoreAccountVault(context, http.originKey))
    val mqttBench by lazy { MqttBenchRuntime(context, account, http) }
    private val current = MutableStateFlow(when {
        trustInvalid -> BackendStatus.TRUST_INVALID
        http.configured -> BackendStatus.CHECKING
        else -> BackendStatus.UNCONFIGURED
    })
    val status = current.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        scope.launch {
            try {
                WorkManager.getInstance(context).cancelUniqueWork("report-outbox-repair")
            } catch (_: IllegalStateException) {
                // An old queued worker also exits without touching the outbox or network.
            }
            account.restore()
        }
    }

    suspend fun checkHealth() {
        if (!http.configured) return
        current.value = try {
            val response = http.request("/health")
            if (response.status == 200 && JSONObject(response.body).get("status") == "UP") {
                BackendStatus.ONLINE
            } else BackendStatus.UNAVAILABLE
        } catch (error: BackendTransportException) {
            if (error.tlsFailure) BackendStatus.TLS_FAILED else BackendStatus.UNAVAILABLE
        } catch (_: IOException) {
            BackendStatus.UNAVAILABLE
        } catch (_: JSONException) {
            BackendStatus.UNAVAILABLE
        }
    }

    companion object {
        private const val LAN_HOST = "hotspot-host"
        private const val PREFS = "debug-lan"

        @Synchronized
        fun setLanHost(context: Context, input: String): BackendRuntime? {
            val current = get(context)
            if (current.lanHost == null) return null
            val endpoints = LanEndpoints.fromHost(input) ?: return null
            if (current.lanHost == endpoints.host) return current
            val app = context.applicationContext
            val preferences = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (!preferences.edit().putString(LAN_HOST, endpoints.host).commit()) return null
            current.scope.cancel()
            return BackendRuntime(app, endpoints.https, current.lanTrust).also { instance = it }
        }

        @Volatile private var instance: BackendRuntime? = null

        fun get(context: Context): BackendRuntime = instance ?: synchronized(this) {
            instance ?: run {
                val app = context.applicationContext
                val baseUrl = BuildConfig.BC_BACKEND_URL
                val lanTrust = runCatching { debugBackendTrust(app) }
                val selected = if (BuildConfig.DEBUG && lanTrust.getOrNull() != null &&
                    LanEndpoints.fromHttps(baseUrl) != null
                ) {
                    val saved = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(LAN_HOST, "")
                    saved?.let(LanEndpoints::fromHost)?.https
                } else null
                BackendRuntime(app, selected ?: baseUrl, lanTrust).also { instance = it }
            }
        }
    }
}
