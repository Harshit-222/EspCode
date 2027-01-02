package org.espcode.core.serial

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

    suspend fun start(scope: CoroutineScope, baudRate: Int = 115200) {
        stop()
        val t = portManager.acquireExclusive(OWNER_ID, baudRate)
        transport = t
        _connected.value = true
        readJob = scope.launch(Dispatchers.IO) {
            while (isActive && t.isOpen) {
                val bytes = t.read(512, 200)
                if (bytes.isNotEmpty()) {
                    ingestChunk(bytes.decodeToString())
                }
            }
        }
    }

    fun ingestChunk(text: String) {
        for (ch in text) {
            if (ch == '\n') {
                val line = partialLine.toString().trimEnd('\r')
                partialLine.setLength(0)
                buffer.append(line)
            } else {
                partialLine.append(ch)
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

    fun clear() {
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
    }
}
