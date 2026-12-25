package app.materialbox.music.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/** The phone's own media volume, so the buttons on its side move this too. */
class MediaVolume(context: Context) : Volume {
    private val audio = context.getSystemService(AudioManager::class.java)
    val fixed = audio.isVolumeFixed
    private val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    private fun real() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    private val _level = MutableStateFlow(real().toFloat() / max)
    override val level: StateFlow<Float> = _level

    init {
        val receiver = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) = look() }
        ContextCompat.registerReceiver(context, receiver, IntentFilter("android.media.VOLUME_CHANGED_ACTION"), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** The phone only has so many steps. Between two of them the line stays where the finger left it. */
    private fun look() { if ((level.value * max).roundToInt() != real()) _level.value = real().toFloat() / max }

    override fun set(to: Float) {
        _level.value = to
        val step = (to * max).roundToInt()
        if (step != real()) runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0) }
    }
}
