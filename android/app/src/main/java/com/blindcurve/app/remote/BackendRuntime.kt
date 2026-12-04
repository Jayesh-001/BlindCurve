package com.blindcurve.app.remote

import android.content.Context
import androidx.work.WorkManager
import com.blindcurve.app.BuildConfig
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONException
import org.json.JSONObject

internal enum class BackendStatus(val label: String) {
    UNCONFIGURED("Backend not configured"), CHECKING("Checking backend"),
    ONLINE("Backend available"), UNAVAILABLE("Backend unavailable"),
}

internal class BackendRuntime private constructor(context: Context) {
    val http = BackendHttp(BuildConfig.BC_BACKEND_URL, BuildConfig.DEBUG)
    val account = AccountSession(HttpAccountApi(http), KeystoreAccountVault(context, http.originKey))
    private val current = MutableStateFlow(if (http.configured) BackendStatus.CHECKING else BackendStatus.UNCONFIGURED)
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
        } catch (_: IOException) {
            BackendStatus.UNAVAILABLE
        } catch (_: JSONException) {
            BackendStatus.UNAVAILABLE
        }
    }

    companion object {
        @Volatile private var instance: BackendRuntime? = null

        fun get(context: Context): BackendRuntime = instance ?: synchronized(this) {
            instance ?: BackendRuntime(context.applicationContext).also { instance = it }
        }
    }
}
