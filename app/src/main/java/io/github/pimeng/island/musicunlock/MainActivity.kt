package io.github.pimeng.island.musicunlock

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pimeng.island.musicunlock.data.MainViewModel
import io.github.pimeng.island.musicunlock.data.UiStyle
import io.github.pimeng.island.musicunlock.hook.HookConstants
import io.github.pimeng.island.musicunlock.ui.md3.Md3RootScreen
import io.github.pimeng.island.musicunlock.ui.miuix.MiuixRootScreen
import io.github.pimeng.island.musicunlock.ui.theme.isThemeDark

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val statusAckReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent?.action == HookConstants.ACTION_STATUS_ACK) {
                viewModel.onHostStatusAck(intent)
            }
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val filter = IntentFilter(HookConstants.ACTION_STATUS_ACK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(statusAckReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(statusAckReceiver, filter)
        }

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val isDark = isThemeDark(state.theme)

            LaunchedEffect(isDark) {
                val barStyle = if (isDark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }

            Crossfade(targetState = state.theme.uiStyle, label = "UiStyleCrossfade") { style ->
                when (style) {
                    UiStyle.MIUIX -> MiuixRootScreen(state = state, viewModel = viewModel)
                    UiStyle.MD3 -> Md3RootScreen(state = state, viewModel = viewModel)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.pingHost()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(statusAckReceiver) }
        super.onDestroy()
    }
}
