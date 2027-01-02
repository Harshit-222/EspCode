package org.espcode.ide.debug

import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DebugLogCollector(private val maxEntries: Int = 5000) {
    private val entries = ArrayDeque<String>(256)
    private val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    @Synchronized
    fun log(tag: String, message: String) {
        val ts = timeFmt.format(Date())
        val line = "[$ts] [$tag] $message"
        if (entries.size >= maxEntries) {
            entries.removeFirst()
        }
        entries.addLast(line)
    }

    @Synchronized
    fun buildReport(hostAbi: String, selectedBoard: String, toolchainReady: Boolean): String {
        val header = buildString {
            appendLine("=== EspCode Debug Log ===")
            appendLine("Generated: ${timeFmt.format(Date())}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
            appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")} (active: $hostAbi)")
            appendLine("Board: $selectedBoard | Toolchain Ready: $toolchainReady")
            appendLine("Entries: ${entries.size}")
            appendLine("=========================")
        }
        return header + entries.joinToString("\n") + "\n"
    }

    fun suggestedFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "espcode-debug-$stamp.log"
    }
}
