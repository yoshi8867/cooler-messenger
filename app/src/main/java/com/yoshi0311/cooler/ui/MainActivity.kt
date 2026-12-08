package com.yoshi0311.cooler.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.yoshi0311.cooler.data.net.Notifier
import com.yoshi0311.cooler.ui.theme.CoolerTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // 머리띠가 늘 파랑이라 상태 표시줄 글자는 늘 밝게
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleLink(intent)
        setContent {
            CoolerTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    MainNavigation(vm)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLink(intent)
    }

    // 화면에 있을 때만 붙어 있는다(화면 돌리기는 끊지 않음)
    override fun onStart() {
        super.onStart()
        vm.onStart()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) vm.onStop()
    }

    /** cooler://pair?u=…&k=… 로 열렸으면 짝짓는다. 열쇠가 든 링크는 어디에도 찍지 않는다 */
    private fun handleLink(intent: Intent?) {
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return   // 최근 앱에서 다시 연 것
        intent.getLongExtra(Notifier.EXTRA_KEY, -1L).takeIf { it >= 0 }?.let { vm.openRequest.value = it }   // 알림을 눌렀다
        val data = intent.data ?: return
        if (data.scheme.equals("cooler", ignoreCase = true)) vm.pairWith(data.toString())
    }
}
