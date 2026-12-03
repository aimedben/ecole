package com.example.vision

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

object SoundFeedbackPlayer {

    private val scope = CoroutineScope(Dispatchers.Default)

    fun playAccepted(enabled: Boolean) {
        if (!enabled) return
        scope.launch {
            playToneSequence(listOf(587.33 to 90, 880.0 to 140)) // D5 -> A5 chime
        }
    }

    fun playAlreadyCheckedIn(enabled: Boolean) {
        if (!enabled) return
        scope.launch {
            playToneSequence(listOf(523.25 to 90, 523.25 to 120)) // Double C5
        }
    }

    fun playUnknown(enabled: Boolean) {
        if (!enabled) return
        scope.launch {
            playToneSequence(listOf(330.0 to 130, 261.63 to 180)) // Soft low alert
        }
    }

    private fun playToneSequence(notes: List<Pair<Double, Int>>) {
        runCatching {
            val sampleRate = 22050
            for ((freqHz, durationMs) in notes) {
                val numSamples = (sampleRate * durationMs) / 1000
                val samples = ShortArray(numSamples)
                for (i in 0 until numSamples) {
                    val env = when {
                        i < numSamples * 0.1 -> i / (numSamples * 0.1)
                        i > numSamples * 0.7 -> (numSamples - i) / (numSamples * 0.3)
                        else -> 1.0
                    }
                    val angle = 2.0 * PI * i * freqHz / sampleRate
                    samples[i] = (sin(angle) * env * Short.MAX_VALUE * 0.35).toInt().toShort()
                }
                val bufferSize = samples.size * 2
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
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
                    .setBufferSizeInBytes(bufferSize)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(samples, 0, samples.size)
                track.play()
                Thread.sleep(durationMs.toLong() + 20L)
                track.stop()
                track.release()
            }
        }
    }
}
