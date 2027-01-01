package org.espcode.ide

import android.content.Context
import android.os.Build
import org.espcode.core.compiler.BuildEngine
import org.espcode.core.flasher.FirmwareUploader
import org.espcode.core.flasher.UsbEspFlasher
import org.espcode.core.flasher.UsbPortManager
import org.espcode.core.project.BoardCatalog
import org.espcode.core.project.SketchRepository
import org.espcode.core.serial.SerialMonitorService
import org.espcode.core.toolchain.HostAbi
import org.espcode.core.toolchain.ToolchainManager
import org.espcode.ide.usb.AndroidUsbPortManager
import java.io.File

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val boardCatalog: BoardCatalog = BoardCatalog()

    val sketchesDir: File = File(appContext.filesDir, "sketches").apply { mkdirs() }
    val toolchainsDir: File = File(appContext.filesDir, "toolchains").apply { mkdirs() }

    val sketchRepository: SketchRepository = SketchRepository(
        workspaceRoot = sketchesDir.toPath(),
        boardCatalog = boardCatalog
    )

    val hostAbi: HostAbi = runCatching {
        HostAbi.selectBest(Build.SUPPORTED_ABIS.toList())
    }.getOrDefault(HostAbi.ARM64_V8A)

    val toolchainManager: ToolchainManager = ToolchainManager(
        toolchainsRoot = toolchainsDir.toPath(),
        hostAbi = hostAbi
    )

    val buildEngine: BuildEngine = BuildEngine(toolchainManager.paths())

    val usbPortManager: UsbPortManager = AndroidUsbPortManager(appContext)

    val firmwareUploader: FirmwareUploader = UsbEspFlasher(usbPortManager)

    val serialMonitorService: SerialMonitorService = SerialMonitorService(usbPortManager)
}
