package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.JVirtuAppShell
import com.example.ui.theme.JVirtuTheme
import com.example.ui.viewmodel.JVirtuViewModel

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      val vm: JVirtuViewModel = viewModel()
      val settings by vm.settings.collectAsStateWithLifecycle()
      JVirtuTheme(dynamicAccent = settings.dynamicAccentEnabled) {
        JVirtuAppShell(viewModel = vm)
      }
    }
  }
}
