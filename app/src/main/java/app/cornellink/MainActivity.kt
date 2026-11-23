package app.cornellink

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import app.cornellink.ui.AppViewModel
import app.cornellink.ui.CornellTheme
import app.cornellink.ui.EditorScreen
import app.cornellink.ui.LibraryScreen
import app.cornellink.ui.ReviewScreen
import app.cornellink.ui.Screen

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { CornellTheme { App(vm) } }
    }

    override fun onStop() {
        super.onStop()
        vm.saveNow()
    }
}

@Composable
private fun App(vm: AppViewModel) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) {
        vm.message?.let { snackbar.showSnackbar(it); vm.message = null }
    }
    BackHandler(enabled = vm.screen != Screen.LIBRARY) { vm.back() }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Surface(Modifier.fillMaxSize().padding(padding), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize()) {
                when (vm.screen) {
                    Screen.LIBRARY -> LibraryScreen(vm)
                    Screen.EDITOR -> EditorScreen(vm)
                    Screen.REVIEW -> ReviewScreen(vm)
                }
            }
        }
    }
}
