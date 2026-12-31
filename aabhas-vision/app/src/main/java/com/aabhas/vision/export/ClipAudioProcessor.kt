package com.aabhas.vision.export

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Applies per-clip gain and a short feedback delay to decoded PCM audio during export. */
@UnstableApi
internal class ClipAudioProcessor(
    volume: Float,
    echoEnabled: Boolean,
    echoLevel: Int
) : BaseAudioProcessor() {
    private val gain = volume.coerceIn(0f, 2f)
    private val wet = if (echoEnabled) echoLevel.coerceIn(0, 100) / 100f * 0.38f else 0f
    private var delayFrames = 0
    private var delayBuffer = FloatArray(0)
    private var framePosition = 0
    private var channels = 0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioProcessor.AudioFormat.NOT_SET
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        delayFrames = ((inputAudioFormat.sampleRate * 0.18f).toInt()).coerceAtLeast(1)
        delayBuffer = FloatArray(delayFrames * channels)
        framePosition = 0
    }

    override fun onReset() {
        delayBuffer = FloatArray(0)
        framePosition = 0
        channels = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytesPerFrame = channels * 2
        if (channels <= 0 || bytesPerFrame <= 0) return
        val inputBytes = inputBuffer.remaining()
        val completeBytes = inputBytes - inputBytes % bytesPerFrame
        val outputBuffer = replaceOutputBuffer(completeBytes).order(ByteOrder.nativeOrder())
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        val frames = completeBytes / bytesPerFrame
        repeat(frames) {
            repeat(channels) { channel ->
                val dry = input.short / 32768f
                val delayIndex = framePosition * channels + channel
                val delayed = if (wet > 0f) delayBuffer[delayIndex] else 0f
                val processed = (dry * gain + delayed * wet).coerceIn(-1f, 1f)
                outputBuffer.putShort((processed * 32767f).roundToInt().coerceIn(-32768, 32767).toShort())
                if (wet > 0f) delayBuffer[delayIndex] = (dry + delayed * 0.22f).coerceIn(-1f, 1f)
            }
            framePosition++
            if (framePosition >= delayFrames) framePosition = 0
        }
        outputBuffer.flip()
    }
}
