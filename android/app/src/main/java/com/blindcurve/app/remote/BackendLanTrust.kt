package com.blindcurve.app.remote

import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

internal class BackendLanTrust(val socketFactory: SSLSocketFactory, val manager: X509TrustManager)
