package com.blindcurve.app.remote

import android.content.Context
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.eclipse.paho.mqttv5.client.IMqttToken
import org.eclipse.paho.mqttv5.client.MqttAsyncClient
import org.eclipse.paho.mqttv5.client.MqttCallback
import org.eclipse.paho.mqttv5.client.MqttConnectionOptions
import org.eclipse.paho.mqttv5.client.MqttDisconnectResponse
import org.eclipse.paho.mqttv5.client.persist.MemoryPersistence
import org.eclipse.paho.mqttv5.common.MqttException
import org.eclipse.paho.mqttv5.common.MqttMessage
import org.eclipse.paho.mqttv5.common.packet.MqttProperties

private const val BENCH_CA = "mqtt-bench-ca.pem"
private const val BROKER = "ssl://127.0.0.1:8883"

internal fun mqttBenchPlatform(context: Context): ((BenchCredentials) -> BenchLink)? {
    val hasBenchCa = try {
        context.assets.list("")?.contains(BENCH_CA) == true
    } catch (_: IOException) {
        false
    }
    if (!hasBenchCa) return null
    return { credentials ->
        try {
            PahoBenchLink(credentials, benchSockets(context))
        } catch (_: GeneralSecurityException) {
            throw BenchUnavailable()
        } catch (_: MqttException) {
            throw BenchUnavailable()
        }
    }
}

private fun benchSockets(context: Context): SSLSocketFactory {
    val ca = context.assets.open(BENCH_CA).use {
        CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
    }
    ca.checkValidity()
    if (ca.basicConstraints < 0) throw BenchUnavailable()
    val trust = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
        load(null, null)
        setCertificateEntry("mqtt-bench", ca)
    }
    val managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
        init(trust)
    }
    return SSLContext.getInstance("TLS").apply { init(null, managers.trustManagers, null) }.socketFactory
}

private class PahoBenchLink(
    private val credentials: BenchCredentials,
    factory: SSLSocketFactory,
) : BenchLink {
    private val sockets = TripSocketFactory(factory)
    private val revoked = AtomicBoolean()
    private val client = MqttAsyncClient(BROKER, credentials.username, MemoryPersistence()).apply {
        setCallback(object : MqttCallback {
            override fun disconnected(response: MqttDisconnectResponse) {
                if (benchAuthorizationEnded(response.returnCode)) revoked.set(true)
            }

            override fun mqttErrorOccurred(error: MqttException) {
                if (benchAuthorizationEnded(error.reasonCode)) revoked.set(true)
            }

            override fun messageArrived(topic: String, message: MqttMessage) {
                // No authenticated physical clock calibration or eligible live geometry is available.
                // All peer data is discarded here and cannot reach the location or advisory path.
            }

            override fun deliveryComplete(token: IMqttToken) = Unit
            override fun connectComplete(reconnect: Boolean, serverURI: String) = Unit
            override fun authPacketArrived(reasonCode: Int, properties: MqttProperties) = Unit
        })
    }

    override suspend fun connect() {
        try {
            coroutineScope {
                val connected = AtomicBoolean()
                val cancelSocket = launch(start = CoroutineStart.UNDISPATCHED) {
                    try { awaitCancellation() } finally {
                        if (!connected.get()) sockets.close()
                    }
                }
                try {
                    runInterruptible {
                        val options = MqttConnectionOptions().apply {
                            setSocketFactory(sockets)
                            setHttpsHostnameVerificationEnabled(true)
                            setUserName(credentials.username)
                            setPassword(credentials.password.toByteArray(Charsets.US_ASCII))
                            setCleanStart(true)
                            setSessionExpiryInterval(0L)
                            setAutomaticReconnect(false)
                            setConnectionTimeout(4)
                            setKeepAliveInterval(5)
                            setMaximumPacketSize(3072L)
                        }
                        val connection = client.connect(options)
                        connection.waitForCompletion(4_500)
                        if (connection.sessionPresent) throw BenchRejected()
                        val subscription = client.subscribe(credentials.peerTopic, 0)
                        subscription.waitForCompletion(1_500)
                        if (subscription.grantedQos?.singleOrNull() != 0) throw BenchRejected()
                    }
                    connected.set(true)
                } finally {
                    cancelSocket.cancel()
                }
            }
        } catch (error: MqttException) {
            if (benchAuthorizationEnded(error.reasonCode) || revoked.get()) throw BenchRejected()
            throw BenchUnavailable()
        }
    }

    override fun state(): BenchLinkState = when {
        revoked.get() -> BenchLinkState.REVOKED
        client.isConnected -> BenchLinkState.CONNECTED
        else -> BenchLinkState.INTERRUPTED
    }

    override fun close() {
        sockets.close()
        try {
            client.disconnectForcibly(0, 0, false)
        } catch (_: MqttException) {
            // The TLS socket is already closed, including an interrupted handshake.
        } finally {
            try { client.close(true) } catch (_: MqttException) { /* Already shutting down. */ }
        }
    }

}

/** Closes even a pending Paho handshake when the parent trip or consent is canceled. */
private class TripSocketFactory(private val delegate: SSLSocketFactory) : SSLSocketFactory() {
    private var active: Socket? = null
    private var closed = false

    @Synchronized
    fun close() {
        closed = true
        try { active?.close() } catch (_: IOException) { /* Nothing remains eligible for use. */ }
        active = null
    }

    @Synchronized
    private fun register(socket: Socket): Socket {
        if (closed || active != null) {
            socket.close()
            throw IOException("MQTT socket is unavailable")
        }
        val secure = socket as SSLSocket
        secure.sslParameters = secure.sslParameters.apply {
            endpointIdentificationAlgorithm = "HTTPS"
            protocols = secure.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
        }
        active = secure
        return secure
    }

    override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
    override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites
    override fun createSocket(): Socket = register(delegate.createSocket())
    override fun createSocket(socket: Socket, host: String, port: Int, autoClose: Boolean): Socket =
        register(delegate.createSocket(socket, host, port, autoClose))
    override fun createSocket(host: String, port: Int): Socket = register(delegate.createSocket(host, port))
    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        register(delegate.createSocket(host, port, localHost, localPort))
    override fun createSocket(host: InetAddress, port: Int): Socket = register(delegate.createSocket(host, port))
    override fun createSocket(host: InetAddress, port: Int, localHost: InetAddress, localPort: Int): Socket =
        register(delegate.createSocket(host, port, localHost, localPort))
}
