package org.espcode.core.flasher

import java.io.ByteArrayOutputStream

object SlipCodec {
    const val END: Byte = 0xC0.toByte()
    const val ESC: Byte = 0xDB.toByte()
    const val ESC_END: Byte = 0xDC.toByte()
    const val ESC_ESC: Byte = 0xDD.toByte()

    fun encode(payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(payload.size + 8)
        out.write(END.toInt() and 0xFF)
        for (b in payload) {
            when (b) {
                END -> {
                    out.write(ESC.toInt() and 0xFF)
                    out.write(ESC_END.toInt() and 0xFF)
                }
                ESC -> {
                    out.write(ESC.toInt() and 0xFF)
                    out.write(ESC_ESC.toInt() and 0xFF)
                }
                else -> out.write(b.toInt() and 0xFF)
            }
        }
        out.write(END.toInt() and 0xFF)
        return out.toByteArray()
    }

    fun decodeFrame(frameBytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(frameBytes.size)
        var i = 0
        while (i < frameBytes.size) {
            val b = frameBytes[i]
            if (b == ESC) {
                require(i + 1 < frameBytes.size) { "Truncated SLIP escape sequence at end of frame." }
                when (val next = frameBytes[i + 1]) {
                    ESC_END -> out.write(END.toInt() and 0xFF)
                    ESC_ESC -> out.write(ESC.toInt() and 0xFF)
                    else -> throw IllegalArgumentException("Invalid SLIP escape byte: 0x${(next.toInt() and 0xFF).toString(16)}")
                }
                i += 2
            } else {
                out.write(b.toInt() and 0xFF)
                i += 1
            }
        }
        return out.toByteArray()
    }
}

class SlipFrameReader {
    private val buffer = ByteArrayOutputStream()
    private var inFrame = false

    fun feed(chunk: ByteArray): List<ByteArray> {
        val completed = mutableListOf<ByteArray>()
        for (b in chunk) {
            if (b == SlipCodec.END) {
                if (inFrame && buffer.size() > 0) {
                    completed += SlipCodec.decodeFrame(buffer.toByteArray())
                    buffer.reset()
                    inFrame = false
                } else {
                    buffer.reset()
                    inFrame = true
                }
            } else if (inFrame) {
                buffer.write(b.toInt() and 0xFF)
            }
        }
        return completed
    }

    fun reset() {
        buffer.reset()
        inFrame = false
    }
}
