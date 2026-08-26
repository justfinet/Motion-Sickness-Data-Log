package com.carsick.recorder

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.carsick.recorder.ui.MainScreen
import com.carsick.recorder.ui.MainViewModel
import com.carsick.recorder.ui.MainViewModelFactory
import com.carsick.recorder.ui.SettingsScreen
import com.carsick.recorder.ui.SettingsViewModel
import com.carsick.recorder.ui.SettingsViewModelFactory

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = appContainer

        setContent {
            CarsickTheme {
                val navController = rememberNavController()
                val mainVm: MainViewModel = viewModel(factory = MainViewModelFactory(container))
                val settingsVm: SettingsViewModel = viewModel(factory = SettingsViewModelFactory(container))

                NavHost(navController = navController, startDestination = "main") {
                    composable("main") {
                        MainScreen(
                            viewModel = mainVm,
                            onOpenSettings = { navController.navigate("settings") }
                        )
                    }
                    composable("settings") {
                        SettingsScreen(viewModel = settingsVm, onBack = { navController.popBackStack("main", false) })
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // 通知点击带回时，ViewModel.init 已会重算刷新。
    }
}

@Composable
private fun CarsickTheme(content: @Composable () -> Unit) {
    // 简洁的 Material3 主题：浅色为主，主色紫。
    val colors = lightColorScheme(
        primary = Color(0xFF6200EE),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFEADDFF),
        onPrimaryContainer = Color(0xFF21005D),
        secondary = Color(0xFF03DAC6),
        background = Color(0xFFF6F4F9),
        surface = Color.White,
        onSurface = Color(0xFF1B1B1F),
        onSurfaceVariant = Color(0xFF6B6B70)
    )
    MaterialTheme(colorScheme = colors, content = content)
}
