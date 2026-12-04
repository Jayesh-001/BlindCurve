package com.blindcurve.app.remote

import java.io.IOException
import java.net.Proxy
import java.net.URI
import java.net.URISyntaxException
import java.nio.ByteBuffer
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionSpec
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSink

class BackendResponse(val status: Int, val body: String, val retryAfterSeconds: Long? = null)

class BackendTransportException internal constructor(
    message: String,
    val requestMayHaveReachedServer: Boolean = true,
    internal val tlsFailure: Boolean = false,
) : IOException(message)

class BackendHttp internal constructor(
    baseUrl: String,
    allowDebugLoopback: Boolean,
    private val lanTrust: BackendLanTrust?,
) {
    constructor(baseUrl: String, allowDebugLoopback: Boolean) : this(baseUrl, allowDebugLoopback, null)

    private val origin = parseOrigin(baseUrl, allowDebugLoopback)
    val configured: Boolean get() = origin != null
    val isDebugLoopback: Boolean get() = origin?.scheme == "http"
    val originKey: String? get() = origin?.toString()?.removeSuffix("/")

    private val client by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .cache(null)
            .callTimeout(CALL_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
            .addNetworkInterceptor { chain ->
                val exchange = checkNotNull(chain.request().tag(Exchange::class.java))
                if (!exchange.start()) throw exchange.failure("Backend request canceled")
                val response = chain.proceed(chain.request())
                if (response.code == 503) {
                    // OkHttp otherwise follows a 503 with Retry-After: 0 even with retries off.
                    exchange.retryAfter = response.retryAfter()
                    response.newBuilder().removeHeader("Retry-After").build()
                } else {
                    response
                }
            }
            .apply {
                if (isDebugLoopback) {
                    proxy(Proxy.NO_PROXY)
                    connectionSpecs(listOf(ConnectionSpec.CLEARTEXT))
                } else {
                    connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
                    lanTrust?.let {
                        proxy(Proxy.NO_PROXY)
                        sslSocketFactory(it.socketFactory, it.manager)
                    }
                }
            }
            .build()
    }

    suspend fun request(
        path: String,
        bearer: String? = null,
        body: String? = null,
        maxBytes: Int = DEFAULT_MAX_BYTES,
        delete: Boolean = false,
    ): BackendResponse {
        val origin = origin ?: throw BackendTransportException("Backend is unconfigured", false)
        val endpoint = path.substringBefore('?')
        val query = path.substringAfter('?', "").ifEmpty { null }
        val maxAllowedBytes = if (endpoint == "/hazards" && body == null) SNAPSHOT_MAX_BYTES else DEFAULT_MAX_BYTES
        if (!API_PATH.matches(endpoint) || endpoint.split('/').any { it == "." || it == ".." } ||
            query?.any { it == '#' || it.code <= 32 || it.code >= 127 } == true ||
            bearer != null && !BEARER_TOKEN.matches(bearer) || maxBytes !in 1..maxAllowedBytes
        ) {
            throw BackendTransportException("Invalid backend request", false)
        }

        val exchange = Exchange()
        val url = origin.newBuilder().encodedPath("/api/v1$endpoint").encodedQuery(query).build()
        val request = Request.Builder().url(url)
            .tag(Exchange::class.java, exchange)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-store")
            .apply {
                if (bearer != null) header("Authorization", "Bearer $bearer")
                if (delete) this.delete() else if (body != null) post(OneShotBody(body.toRequestBody(JSON)))
            }
            .build()

        return withTimeoutOrNull(CALL_TIMEOUT_MILLIS) {
            suspendCancellableCoroutine { continuation ->
                val call = client.newCall(request)
                continuation.invokeOnCancellation {
                    exchange.cancelBeforeSend()
                    call.cancel()
                }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        val failure = exchange.failure("Backend request failed")
                        continuation.resumeWithException(BackendTransportException(
                            "Backend request failed", failure.requestMayHaveReachedServer, e is javax.net.ssl.SSLException,
                        ))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val result = try {
                            response.use {
                                BackendResponse(
                                    it.code,
                                    it.body.readBounded(maxBytes),
                                    parseRetryAfter(
                                        if (it.code == 503) exchange.retryAfter else it.retryAfter(),
                                    ),
                                )
                            }
                        } catch (failure: BackendTransportException) {
                            continuation.resumeWithException(failure)
                            return
                        } catch (_: IOException) {
                            continuation.resumeWithException(exchange.failure("Backend response was unreadable"))
                            return
                        }
                        continuation.resume(result)
                    }
                })
            }
        } ?: throw exchange.failure("Backend request timed out")
    }

    private class Exchange {
        private enum class State { PENDING, STARTED, CANCELED }

        private val state = AtomicReference(State.PENDING)
        var retryAfter: String? = null

        fun start(): Boolean = state.compareAndSet(State.PENDING, State.STARTED)

        fun cancelBeforeSend() {
            state.compareAndSet(State.PENDING, State.CANCELED)
        }

        fun failure(message: String) = BackendTransportException(message, state.get() == State.STARTED)
    }

    private class OneShotBody(private val body: RequestBody) : RequestBody() {
        override fun contentType(): MediaType? = body.contentType()
        override fun contentLength(): Long = body.contentLength()
        override fun isOneShot(): Boolean = true
        override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
    }

    companion object {
        const val DEFAULT_MAX_BYTES = 256 * 1024
        const val SNAPSHOT_MAX_BYTES = 4 * 1024 * 1024
        private const val CALL_TIMEOUT_MILLIS = 15_000L
        private val API_PATH = Regex("(?:/[a-zA-Z0-9._~-]+)+")
        private val BEARER_TOKEN = Regex("[A-Za-z0-9._~+/-]+=*")
        private val JSON = "application/json; charset=utf-8".toMediaType()

        private fun parseOrigin(raw: String, allowDebugLoopback: Boolean): HttpUrl? {
            val value = raw.trim()
            val uri = try {
                URI(value)
            } catch (_: URISyntaxException) {
                return null
            }
            if (uri.host == null || uri.port !in -1..65535 || uri.port == 0 ||
                uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null ||
                uri.rawPath !in setOf("", "/", "/api/v1", "/api/v1/")
            ) return null
            val url = value.toHttpUrlOrNull() ?: return null
            if (!url.isHttps && (!allowDebugLoopback || uri.rawAuthority != "127.0.0.1:8080")) return null
            return url.newBuilder().encodedPath("/").build()
        }

        private fun Response.retryAfter(): String? = headers.values("Retry-After").singleOrNull()

        internal fun parseRetryAfter(value: String?, now: Instant = Instant.now()): Long? {
            if (value.isNullOrEmpty()) return null
            if (value.all { it in '0'..'9' }) return value.toLongOrNull()
            val retryAt = try {
                ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
            } catch (_: DateTimeParseException) {
                return null
            }
            val delay = Duration.between(now, retryAt)
            if (delay.isNegative) return 0
            return delay.seconds + if (delay.nano == 0) 0 else 1
        }

        internal fun ResponseBody.readBounded(maxBytes: Int): String {
            val limit = maxBytes.toLong()
            if (contentLength() > limit) throw BackendTransportException("Backend response exceeded its limit")
            val buffer = Buffer()
            val source = source()
            while (source.read(buffer, minOf(8192L, limit + 1 - buffer.size)) != -1L) {
                if (buffer.size > limit) {
                    throw BackendTransportException("Backend response exceeded its limit")
                }
            }
            return Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(buffer.readByteArray())).toString()
        }
    }
}
