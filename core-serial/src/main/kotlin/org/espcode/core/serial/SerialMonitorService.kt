package org.espcode.core.serial

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.espcode.core.flasher.SerialTransport
import org.espcode.core.flasher.UsbPortManager
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

enum class LineEnding(val suffix: String) {
    NL("\n"),
    CR("\r"),
    CRLF("\r\n"),
    NONE("")
}

class LineRingBuffer(private val capacity: Int = 10_000) {
    init {
        require(capacity > 0) { "Capacity must be positive." }
    }

    private val deque = ArrayDeque<String>(minOf(capacity, 256))

    @Synchronized
    fun append(line: String) {
        if (deque.size >= capacity) {
            deque.removeFirst()
        }
        deque.addLast(line)
    }

    @Synchronized
    fun clear() {
        deque.clear()
    }

    @Synchronized
    fun snapshot(): List<String> = deque.toList()
}

class SerialMonitorService(
    private val portManager: UsbPortManager,
    private val maxLines: Int = 10_000
) {
    private val buffer = LineRingBuffer(maxLines)
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private var transport: SerialTransport? = null
    private var readJob: Job? = null
    private var partialLine = StringBuilder()
    private var pending = ByteArray(0)
    private val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)

    suspend fun start(scope: CoroutineScope, baudRate: Int = 115200) {
        stop()
        pending = ByteArray(0)
        val t = portManager.acquireExclusive(OWNER_ID, baudRate)
        transport = t
        _connected.value = true
        readJob = scope.launch(Dispatchers.IO) {
            var failure: String? = null
            try {
                while (isActive && t.isOpen) {
                    val bytes = t.read(512, 200)
                    if (bytes.isNotEmpty()) {
                        ingestBytes(bytes)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Unplugging the board makes read() throw; that must not crash the app.
                failure = e.message ?: "USB read failed"
            }
            if (isActive) {
                ingestChunk("\n[serial disconnected${failure?.let { ": $it" }.orEmpty()}]\n")
                transport = null
                _connected.value = false
                portManager.releaseExclusive(OWNER_ID)
            }
        }
    }

    /** Decodes UTF-8 across reads, keeping a split multi-byte character for the next chunk. */
    @Synchronized
    fun ingestBytes(bytes: ByteArray) {
        val input = ByteBuffer.wrap(pending + bytes)
        val output = CharBuffer.allocate(input.remaining() + 1)
        decoder.reset()
        decoder.decode(input, output, false)
        pending = ByteArray(input.remaining()).also { input.get(it) }
        output.flip()
        ingestChunk(output.toString())
    }

    @Synchronized
    fun ingestChunk(text: String) {
        for (ch in text) {
            if (ch == '\n') {
                val line = partialLine.toString().trimEnd('\r')
                partialLine.setLength(0)
                buffer.append(line)
            } else {
                partialLine.append(ch)
                if (partialLine.length >= MAX_LINE_LENGTH) {
                    buffer.append(partialLine.toString())
                    partialLine.setLength(0)
                }
            }
        }
        _lines.value = buffer.snapshot()
    }

    fun sendLine(text: String, lineEnding: LineEnding = LineEnding.NL) {
        val t = transport ?: throw IllegalStateException("Serial monitor is not connected.")
        val payload = (text + lineEnding.suffix).encodeToByteArray()
        t.write(payload)
    }

    suspend fun resetBoard(pulseMs: Long = 50L) {
        val t = transport ?: throw IllegalStateException("Serial monitor is not connected.")
        t.setDtr(false)
        t.setRts(true)
        delay(pulseMs)
        t.setRts(false)
    }

    @Synchronized
    fun clear() {
        pending = ByteArray(0)
        partialLine.setLength(0)
        buffer.clear()
        _lines.value = emptyList()
    }

    fun stop() {
        readJob?.cancel()
        readJob = null
        transport = null
        _connected.value = false
        portManager.releaseExclusive(OWNER_ID)
    }

    companion object {
        const val OWNER_ID = "serial-monitor"
        private const val MAX_LINE_LENGTH = 4096
    }
}
