package com.blindcurve.app.platform

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.blindcurve.app.domain.bend.AdvisoryAudio
import com.blindcurve.app.domain.bend.AudioAvailability
import java.io.File
import java.io.IOException
import java.util.Locale

/** Pre-renders a fixed sentence. Precise location and warning deadlines never enter TTS. */
internal class OfflineAdvisoryAudio(context: Context, private val cue: Cue = Cue.BEND) : AdvisoryAudio {
    enum class Cue(val sentence: String) {
        BEND("Blind turn ahead. Slow down and proceed cautiously."),
        SYNTHETIC_ENCOUNTER("Synthetic oncoming vehicle."),
    }
    private val sentence = cue.sentence
    private val app = context.applicationContext
    private val manager = app.getSystemService(AudioManager::class.java)
    private val notification = app.getSystemService(NotificationManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private var engine: TextToSpeech? = null
    private var player: MediaPlayer? = null
    private var file: File? = null
    private var rewinding = false
    private var progressObserved = false
    private var attemptActive = false
    private var focusHeld = false
    private var closed = false
    private var status = AudioAvailability.INITIALIZING
    private var retryAfterMillis = 0L
    private val initTimeout = Runnable { makeUnavailable() }
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .setAcceptsDelayedFocusGain(false)
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener({ change ->
            if (change < 0 && focusHeld && !closed) {
                stop()
                temporarilyBlocked(AudioAvailability.FOCUS_DENIED)
            }
        }, handler)
        .build()

    init {
        handler.postDelayed(initTimeout, 15_000)
        try {
            engine = TextToSpeech(app) { result -> handler.post { initialize(result) } }
        } catch (_: RuntimeException) {
            makeUnavailable()
        }
    }

    override fun availability(): AudioAvailability {
        if (closed) return AudioAvailability.IDLE
        if (status == AudioAvailability.INITIALIZING || status == AudioAvailability.UNAVAILABLE ||
            status == AudioAvailability.PLAYBACK_ERROR
        ) return status
        if (!canPlayByPolicy()) return AudioAvailability.SILENCED
        if (SystemClock.elapsedRealtime() < retryAfterMillis) return status
        return if (rewinding) AudioAvailability.INITIALIZING else AudioAvailability.READY
    }

    override fun play(stillEligible: () -> Boolean): Boolean {
        val audio = manager ?: return false
        val clip = player ?: return false
        if (availability() != AudioAvailability.READY || !stillEligible()) return false
        val granted = try {
            audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } catch (_: RuntimeException) {
            false
        }
        if (!granted) {
            temporarilyBlocked(AudioAvailability.FOCUS_DENIED)
            return false
        }
        focusHeld = true
        if (!canPlayByPolicy() || !stillEligible()) {
            stop()
            return false
        }
        progressObserved = false
        try {
            clip.start()
            attemptActive = true
        } catch (_: RuntimeException) {
            makeUnavailable(AudioAvailability.PLAYBACK_ERROR)
            return false
        }
        return true
    }

    override fun playbackStarted(): Boolean {
        if (attemptActive && !progressObserved) {
            progressObserved = try {
                (player?.currentPosition ?: 0) > 0
            } catch (_: RuntimeException) {
                false
            }
        }
        return progressObserved
    }

    private fun canPlayByPolicy(): Boolean = try {
        manager != null && manager.ringerMode == AudioManager.RINGER_MODE_NORMAL &&
            manager.getStreamVolume(AudioManager.STREAM_MUSIC) > 0 &&
            !manager.isStreamMute(AudioManager.STREAM_MUSIC) &&
            notification?.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL
    } catch (_: RuntimeException) {
        false
    }

    private fun initialize(result: Int) {
        val tts = engine ?: return
        if (closed || status != AudioAvailability.INITIALIZING) return
        if (result != TextToSpeech.SUCCESS) return makeUnavailable()
        try {
            val voice = tts.voices?.filter {
                it.locale.language == Locale.ENGLISH.language && !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
            }?.maxByOrNull { it.quality }
            if (voice == null || tts.setVoice(voice) != TextToSpeech.SUCCESS) return makeUnavailable()
            val clip = File.createTempFile("bend-advisory-", ".wav", app.cacheDir)
            file = clip
            val listener = object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String) = Unit
                override fun onDone(utteranceId: String) { handler.post { loadClip(clip) } }
                @Deprecated("Required by UtteranceProgressListener")
                override fun onError(utteranceId: String) { handler.post { makeUnavailable() } }
            }
            if (tts.setOnUtteranceProgressListener(listener) != TextToSpeech.SUCCESS ||
                tts.synthesizeToFile(sentence, Bundle(), clip, "offline-advisory") != TextToSpeech.SUCCESS
            ) makeUnavailable()
        } catch (_: RuntimeException) {
            makeUnavailable()
        } catch (_: IOException) {
            makeUnavailable()
        }
    }

    private fun loadClip(clip: File) {
        if (closed || status != AudioAvailability.INITIALIZING) return
        try {
            if (clip.length() !in 1..1_000_000) return makeUnavailable()
            val audio = MediaPlayer()
            player = audio
            audio.setAudioAttributes(attributes)
            audio.setOnPreparedListener { prepared ->
                if (!closed && player === prepared) {
                    if (prepared.duration in 1..8_000) {
                        handler.removeCallbacks(initTimeout)
                        releaseSynthesis()
                        status = AudioAvailability.READY
                    } else makeUnavailable()
                }
            }
            audio.setOnSeekCompleteListener { if (player === it) rewinding = false }
            audio.setOnCompletionListener {
                if (!closed && player === it && attemptActive) {
                    progressObserved = true
                    stop()
                }
            }
            audio.setOnErrorListener { failed, _, _ ->
                if (!closed && player === failed) makeUnavailable(AudioAvailability.PLAYBACK_ERROR)
                true
            }
            audio.setDataSource(clip.absolutePath)
            audio.prepareAsync()
        } catch (_: RuntimeException) {
            makeUnavailable()
        } catch (_: IOException) {
            makeUnavailable()
        }
    }

    private fun temporarilyBlocked(reason: AudioAvailability) {
        status = reason
        retryAfterMillis = SystemClock.elapsedRealtime() + 1_000
    }

    private fun makeUnavailable(reason: AudioAvailability = AudioAvailability.UNAVAILABLE) {
        if (closed) return
        handler.removeCallbacks(initTimeout)
        releasePlayback()
        releaseSynthesis()
        status = reason
    }

    private fun releaseSynthesis() {
        engine?.shutdown()
        engine = null
        file?.delete()
        file = null
    }

    override fun stop() {
        val audio = player
        if (attemptActive && audio != null) {
            if (cue == Cue.SYNTHETIC_ENCOUNTER) {
                // The run permits one submission. Release even if native playback has not started.
                makeUnavailable()
                return
            }
            playbackStarted()
            attemptActive = false
            try {
                if (audio.isPlaying) audio.pause()
                rewinding = true
                audio.seekTo(0L, MediaPlayer.SEEK_CLOSEST)
            } catch (_: RuntimeException) {
                releasePlayback()
                status = AudioAvailability.UNAVAILABLE
            }
        }
        releaseFocus()
    }

    private fun releaseFocus() {
        if (focusHeld) manager?.abandonAudioFocusRequest(focus)
        focusHeld = false
    }

    private fun releasePlayback() {
        attemptActive = false
        rewinding = false
        player?.release()
        player = null
        releaseFocus()
    }

    override fun close() {
        if (closed) return
        closed = true
        handler.removeCallbacks(initTimeout)
        releasePlayback()
        releaseSynthesis()
    }

}
