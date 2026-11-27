package cn.armpal.rehab.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import com.pico.spatial.audio.SpatialAudioTrackExtension
import com.pico.spatial.core.ecs.Entity
import kotlin.math.PI
import kotlin.math.sin

/**
 * 短提示音,挂在纠正侧窗方向的实体上。
 * 设备不支持或绑定失败时静默,训练和文字反馈照常。
 * 方向感需要真机确认,模拟器里只验证调用不崩溃。
 */
object SpatialCue {

    private const val TAG = "SpatialCue"
    private const val SAMPLE_RATE = 16000

    @Volatile
    var enabled: Boolean = true

    private var track: AudioTrack? = null
    private var ready = false
    private var lastPlayedAt = 0L

    fun attach(context: Context, entity: Entity) {
        release()
        runCatching {
            val pcm = beep()
            val extension = SpatialAudioTrackExtension()
            val builder = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size)
            extension.spatialAudioTrackExtensionConfig(
                SpatialAudioTrackExtension.SpatialAudioMode.OBJECT,
                false,
                builder,
            )
            extension.attachToEntityWithBuilder(entity, builder)
            val audio = builder.build()
            audio.write(pcm, 0, pcm.size)
            track = audio
            ready = true
            Log.i(TAG, "spatial cue ready")
        }.onFailure {
            ready = false
            track = null
            Log.w(TAG, "spatial cue unavailable, keep text feedback", it)
        }
    }

    /** 反馈变差或达标时轻响一声。4 秒内不重复。 */
    fun play() {
        if (!enabled || !ready) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastPlayedAt < 4000L) return
        lastPlayedAt = now
        runCatching {
            track?.stop()
            track?.reloadStaticData()
            track?.play()
        }.onFailure {
            Log.w(TAG, "play failed", it)
        }
    }

    fun release() {
        ready = false
        runCatching {
            track?.stop()
            track?.release()
        }
        track = null
    }

    private fun beep(): ByteArray {
        val count = (SAMPLE_RATE * 0.08f).toInt()
        val out = ByteArray(count * 2)
        for (i in 0 until count) {
            val env = when {
                i < count * 0.1f -> i / (count * 0.1f)
                i > count * 0.7f -> (count - i) / (count * 0.3f)
                else -> 1f
            }.coerceIn(0f, 1f)
            val sample = sin(2.0 * PI * 880.0 * i / SAMPLE_RATE) * env * 0.2
            val value = (sample * 32767).toInt().coerceIn(-32767, 32767)
            out[i * 2] = (value and 0xff).toByte()
            out[i * 2 + 1] = (value shr 8).toByte()
        }
        return out
    }
}
