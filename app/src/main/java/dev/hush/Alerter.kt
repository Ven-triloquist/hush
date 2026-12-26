package dev.hush

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.provider.Settings

/**
 * Plays sounds and vibrations itself. While Hush has taken over notification sounds (Android's
 * listener hint "disable notification effects"), every notification that should still alert is
 * played from here; muted ones are simply not played.
 */
object Alerter {
    class Profile(
        val sound: Uri?,
        val pattern: LongArray?,
        val attrs: AudioAttributes?,
        /** In vibrate mode, vibrate with the default pattern when there is a sound but no pattern. */
        val vibrateFallback: Boolean = true,
    )

    val DEFAULT_VIB = longArrayOf(0, 250, 250, 250)

    /** Ready-made vibration patterns (off, on, off, on … in milliseconds). */
    val PRESETS: Map<String, LongArray> = linkedMapOf(
        "short" to longArrayOf(0, 150),
        "double" to longArrayOf(0, 120, 120, 120),
        "long" to longArrayOf(0, 700),
        "heartbeat" to longArrayOf(0, 80, 120, 80, 600, 80, 120, 80),
        "sos" to longArrayOf(0, 100, 100, 100, 100, 100, 300, 300, 100, 300, 100, 300, 300, 100, 100, 100, 100, 100),
    )

    private var ringtone: Ringtone? = null
    private var lastPlay = 0L

    fun fromChannel(ch: NotificationChannel?): Profile {
        if (ch == null) return Profile(Settings.System.DEFAULT_NOTIFICATION_URI, null, null)
        val pattern = if (ch.shouldVibrate()) ch.vibrationPattern ?: DEFAULT_VIB else null
        return Profile(ch.sound, pattern, ch.audioAttributes)
    }

    fun default(): Profile = Profile(Settings.System.DEFAULT_NOTIFICATION_URI, null, null)

    fun custom(a: Action, base: Profile): Profile {
        val sound = when (a.sound) {
            "app" -> base.sound
            "none", "" -> null
            else -> Uri.parse(a.sound)
        }
        val pattern = when {
            a.vibration == "app" -> base.pattern
            a.vibration == "none" -> null
            a.vibration.startsWith("custom:") -> parsePattern(a.vibration.removePrefix("custom:"))
            else -> PRESETS[a.vibration] ?: base.pattern
        }
        return Profile(sound, pattern, base.attrs, vibrateFallback = a.vibration != "none")
    }

    fun parsePattern(s: String): LongArray? =
        s.split(',').mapNotNull { it.trim().toLongOrNull() }.takeIf { it.size >= 2 && it.any { v -> v > 0 } }?.toLongArray()

    /**
     * Plays a profile the way Android would: nothing on silent or in a call, only vibration on
     * vibrate. buzzInCall: vibrate during a call too (for a rule's own alert).
     * Returns what happened, for the log.
     */
    fun play(ctx: Context, p: Profile, checkDnd: Boolean = false, force: Boolean = false, buzzInCall: Boolean = false): String {
        if (checkDnd) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL) return "dnd"
        }
        val am = ctx.getSystemService(AudioManager::class.java)
        val mode = am.ringerMode
        if (mode == AudioManager.RINGER_MODE_SILENT) return "silent"
        val inCall = am.mode != AudioManager.MODE_NORMAL
        if (inCall && !buzzInCall) return "in a call"
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastPlay < 1500) return "skipped (just played)"
        lastPlay = now
        var done = ""
        if (mode == AudioManager.RINGER_MODE_NORMAL && !inCall && p.sound != null && playSound(ctx, p)) done = "sound"
        val vib = p.pattern
            ?: if (p.vibrateFallback && mode == AudioManager.RINGER_MODE_VIBRATE && p.sound != null) DEFAULT_VIB else null
        if (vib != null && vibrate(ctx, vib)) done = if (done.isEmpty()) "vibration" else "$done + vibration"
        return done.ifEmpty { "nothing to play" }
    }

    private fun playSound(ctx: Context, p: Profile): Boolean {
        return try {
            val r = RingtoneManager.getRingtone(ctx, p.sound) ?: return false
            r.audioAttributes = p.attrs ?: AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            ringtone?.stop()
            ringtone = r
            r.play()
            true
        } catch (e: Exception) {
            HushLog.add("Sound failed: ${e.message}")
            false
        }
    }

    fun vibrate(ctx: Context, pattern: LongArray): Boolean = try {
        val v = ctx.getSystemService(VibratorManager::class.java).defaultVibrator
        v.vibrate(
            VibrationEffect.createWaveform(pattern, -1),
            VibrationAttributes.createForUsage(VibrationAttributes.USAGE_NOTIFICATION),
        )
        true
    } catch (e: Exception) {
        false
    }

    /** Buzzes while a finger is held on the pattern pad. */
    fun hold(ctx: Context) {
        runCatching {
            ctx.getSystemService(VibratorManager::class.java).defaultVibrator
                .vibrate(VibrationEffect.createOneShot(5000, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    fun stopVibration(ctx: Context) {
        runCatching { ctx.getSystemService(VibratorManager::class.java).defaultVibrator.cancel() }
    }
}
