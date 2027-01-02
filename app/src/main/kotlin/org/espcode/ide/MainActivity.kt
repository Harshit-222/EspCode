package org.espcode.ide

import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import org.espcode.ide.ui.EditorViewModel
import org.espcode.ide.ui.EspCodeApp
import org.espcode.ide.ui.theme.AppThemeMode

class MainActivity : ComponentActivity() {
    private lateinit var appContainer: AppContainer
    private lateinit var editorViewModel: EditorViewModel

    private val saveLogLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val report = editorViewModel.buildDebugLogReport()
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(report.encodeToByteArray())
            } ?: error("Unable to open output stream")
        }.onSuccess {
            editorViewModel.appendConsole("Saved debug log to $uri", tag = "DEBUG")
            Toast.makeText(this, "Debug log saved", Toast.LENGTH_SHORT).show()
        }.onFailure { err ->
            editorViewModel.appendConsole("Failed to save debug log: ${err.message}", tag = "DEBUG")
            Toast.makeText(this, "Save failed: ${err.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("espcode_prefs", Context.MODE_PRIVATE)
        val savedTheme = runCatching {
            AppThemeMode.valueOf(prefs.getString("theme_mode", AppThemeMode.DARK.name) ?: AppThemeMode.DARK.name)
        }.getOrDefault(AppThemeMode.DARK)

        appContainer = AppContainer(this)
        editorViewModel = EditorViewModel(
            sketchRepository = appContainer.sketchRepository,
            boardCatalog = appContainer.boardCatalog,
            toolchainManager = appContainer.toolchainManager,
            buildEngine = appContainer.buildEngine,
            libraryManager = appContainer.libraryManager,
            usbPortManager = appContainer.usbPortManager,
            firmwareUploader = appContainer.firmwareUploader,
            serialMonitorService = appContainer.serialMonitorService,
            otaDiscoveryService = appContainer.otaDiscoveryService,
            debugLogCollector = appContainer.debugLogCollector,
            workGuard = appContainer.workGuard
        )

        setContent {
            EspCodeApp(
                viewModel = editorViewModel,
                initialThemeMode = savedTheme,
                onThemeModeChanged = { mode ->
                    prefs.edit().putString("theme_mode", mode.name).apply()
                },
                onExportDebugLog = {
                    saveLogLauncher.launch(editorViewModel.suggestedDebugLogFileName())
                }
            )
        }
    }

    override fun onStop() {
        if (::editorViewModel.isInitialized) {
            editorViewModel.saveIfDirty()
        }
        super.onStop()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::editorViewModel.isInitialized) {
            editorViewModel.dispose()
        }
    }
}
