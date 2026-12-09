package com.example.voice

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object WavEncoder {
    fun encodePcm16Mono(pcmBytes: ByteArray, sampleRateHz: Int = 16_000): ByteArray {
        val totalDataLen = pcmBytes.size + 36
        val byteRate = sampleRateHz * 2 // 16-bit mono = 2 bytes per sample
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(totalDataLen)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM chunk size
            putShort(1.toShort()) // AudioFormat = 1 (PCM)
            putShort(1.toShort()) // NumChannels = 1 (Mono)
            putInt(sampleRateHz)
            putInt(byteRate)
            putShort(2.toShort()) // BlockAlign = 2
            putShort(16.toShort()) // BitsPerSample = 16
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcmBytes.size)
        }.array()

        return ByteArrayOutputStream(44 + pcmBytes.size).apply {
            write(header)
            write(pcmBytes)
        }.toByteArray()
    }
}
