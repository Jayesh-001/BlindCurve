package com.blindcurve.app.platform

import android.content.Context

internal object AdvisoryAudioPreference {
    fun enabled(context: Context): Boolean = preferences(context).getBoolean("enabled", true)

    fun set(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean("enabled", enabled).apply()
    }

    private fun preferences(context: Context) =
        context.getSharedPreferences("advisory_audio", Context.MODE_PRIVATE)
}
