package com.jarvis.core.voice

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** PCM16 helpers: RMS level and WAV wrapping/parsing. */
object Pcm {
    fun rms(pcm: ByteArray, length: Int = pcm.size): Float {
        val samples = length / 2
        if (samples == 0) return 0f
        var sum = 0.0
        var i = 0
        while (i + 1 < length) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort().toInt()
            sum += s.toDouble() * s
            i += 2
        }
        return (sqrt(sum / samples) / 32768.0).toFloat()
    }

    fun wav(pcm: ByteArray, sampleRate: Int, channels: Int = 1): ByteArray {
        val out = ByteArrayOutputStream(44 + pcm.size)
        val bb = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()); bb.putInt(36 + pcm.size); bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()); bb.putInt(16); bb.putShort(1); bb.putShort(channels.toShort())
        bb.putInt(sampleRate); bb.putInt(sampleRate * channels * 2); bb.putShort((channels * 2).toShort()); bb.putShort(16)
        bb.put("data".toByteArray()); bb.putInt(pcm.size)
        out.write(bb.array()); out.write(pcm)
        return out.toByteArray()
    }

    data class WavHeader(val sampleRate: Int, val channels: Int, val dataOffset: Int)

    /** Parses a (possibly streamed) WAV header. Returns null until the `data` chunk header is present. */
    fun parseWavHeader(bytes: ByteArray, length: Int = bytes.size): WavHeader? {
        if (length < 12) return null
        val bb = ByteBuffer.wrap(bytes, 0, length).order(ByteOrder.LITTLE_ENDIAN)
        if (String(bytes, 0, 4) != "RIFF" || String(bytes, 8, 4) != "WAVE") return null
        var pos = 12
        var rate = 0
        var ch = 1
        while (pos + 8 <= length) {
            val id = String(bytes, pos, 4)
            val size = bb.getInt(pos + 4)
            if (id == "fmt " && pos + 16 <= length) {
                ch = bb.getShort(pos + 10).toInt()
                rate = bb.getInt(pos + 12)
            }
            if (id == "data") return if (rate > 0) WavHeader(rate, ch, pos + 8) else null
            pos += 8 + size + (size and 1)
        }
        return null
    }
}
