package org.espcode.ide

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import org.espcode.ide.ui.EditorViewModel
import org.espcode.ide.ui.EspCodeApp

class MainActivity : ComponentActivity() {
    private lateinit var appContainer: AppContainer
    private lateinit var editorViewModel: EditorViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appContainer = AppContainer(this)
        editorViewModel = EditorViewModel(
            sketchRepository = appContainer.sketchRepository,
            boardCatalog = appContainer.boardCatalog,
            toolchainManager = appContainer.toolchainManager,
            buildEngine = appContainer.buildEngine,
            usbPortManager = appContainer.usbPortManager,
            firmwareUploader = appContainer.firmwareUploader,
            serialMonitorService = appContainer.serialMonitorService
        )

        setContent {
            EspCodeApp(viewModel = editorViewModel)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::editorViewModel.isInitialized) {
            editorViewModel.dispose()
        }
    }
}
