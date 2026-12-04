package com.blindcurve.app.remote

import android.content.Context

@Suppress("UNUSED_PARAMETER")
internal fun mqttBenchPlatform(context: Context, backendOrigin: String?): ((BenchCredentials) -> BenchLink)? = null

@Suppress("UNUSED_PARAMETER")
internal fun debugBackendTrust(context: Context): BackendLanTrust? = null
