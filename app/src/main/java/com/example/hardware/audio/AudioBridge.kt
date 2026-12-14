package com.example.hardware.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

data class AudioHardwareStatus(
    val hasMicPermission: Boolean,
    val outputMode: String,
    val sampleRateHz: Int,
    val activeInputDb: Float
)

class AudioBridge(private val context: Context) {

    fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun getOutputSummary(): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return if (devices.isEmpty()) "Default Speaker" else "${devices.size} output route(s) ready"
    }

    @SuppressLint("MissingPermission")
    suspend fun monitorMicrophone(
        durationMs: Long = 4000L,
        onLevelDb: (Float) -> Unit
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (!hasRecordAudioPermission()) {
            return@withContext Result.failure(SecurityException("RECORD_AUDIO permission not granted."))
        }
        val sampleRate = 44100
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2048)

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return@withContext Result.failure(IllegalStateException("AudioRecord failed to initialize."))
        }

        return@withContext runCatching {
            val buffer = ShortArray(minBuf / 2)
            recorder.startRecording()
            val start = System.currentTimeMillis()
            var framesRead = 0
            while (isActive && System.currentTimeMillis() - start < durationMs) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0) {
                    framesRead += read
                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val sample = buffer[i].toDouble()
                        sumSq += sample * sample
                    }
                    val rms = sqrt(sumSq / read)
                    val db = if (rms > 1.0) (20.0 * log10(rms / 32767.0)).toFloat() else -90f
                    onLevelDb(db)
                }
            }
            recorder.stop()
            recorder.release()
            framesRead
        }.onFailure {
            runCatching { recorder.release() }
        }
    }

    suspend fun playSpeakerTestTone(freqHz: Double = 528.0, durationMs: Int = 350) = withContext(Dispatchers.IO) {
        val sampleRate = 44100
        val count = (sampleRate * durationMs) / 1000
        val samples = ShortArray(count) { i ->
            val angle = 2.0 * Math.PI * i * freqHz / sampleRate
            (sin(angle) * 0.25 * Short.MAX_VALUE).toInt().toShort()
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(samples.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()

        runCatching {
            track.write(samples, 0, samples.size)
            track.play()
            kotlinx.coroutines.delay(durationMs.toLong() + 60L)
            track.stop()
        }
        track.release()
    }
}
