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
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.yoshi0311.cooler.data.net.Notifier
import com.yoshi0311.cooler.ui.theme.CoolerTheme
import dagger.hilt.android.AndroidEntryPoint

/** 키보드 높이(px). 창이 알려 주는 마지막 값 그대로 */
private val imeBottom = mutableIntStateOf(0)

/**
 * 키보드만큼 아래를 비운다(이 칸 아래에 이미 있는 것 — 아래 탭 띠 등 — 은 빼고).
 * imePadding() 은 키보드가 내려가는 도중에 화면이 바뀌면 올라간 채로 굳는 일이 있어 쓰지 않는다.
 * ponytail: 키보드와 한 몸으로 움직이는 게 아니라 같은 때에 비슷한 빠르기로 따로 움직인다
 */
@Composable
fun Modifier.keyboardPadding(): Modifier {
    var below by remember { mutableIntStateOf(0) }
    val root = LocalView.current.rootView
    val pad by animateDpAsState(with(LocalDensity.current) { (imeBottom.intValue - below).coerceAtLeast(0).toDp() }, tween(250))
    return onGloballyPositioned { below = root.height - (it.positionInWindow().y + it.size.height).toInt() }.padding(bottom = pad)
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private val msgsVm: MessagesViewModel by viewModels()
    private val writeVm: ComposeViewModel by viewModels()
    private val orgVm: OrgViewModel by viewModels()
    private val ttVm: TimetableViewModel by viewModels()
    private val settingsVm: SettingsViewModel by viewModels()
    private val agentVm: AgentViewModel by viewModels()
    private val filesVm: PcFilesViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // 머리띠가 늘 파랑이라 상태 표시줄 글자는 늘 밝게
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        loadAccent(this)
        if (savedInstanceState == null) handleLink(intent)
        ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { v, i ->
            imeBottom.intValue = i.getInsets(WindowInsetsCompat.Type.ime()).bottom
            ViewCompat.onApplyWindowInsets(v, i)
        }
        setContent {
            CoolerTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    MainNavigation(vm, msgsVm, writeVm, orgVm, ttVm, settingsVm, agentVm, filesVm)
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

    /** cooler://pair?u=…&k=… 로 열렸으면 연동한다. 열쇠가 든 링크는 어디에도 찍지 않는다 */
    private fun handleLink(intent: Intent?) {
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return   // 최근 앱에서 다시 연 것
        intent.getLongExtra(Notifier.EXTRA_KEY, -1L).takeIf { it >= 0 }?.let { vm.openRequest.value = it }   // 알림을 눌렀다
        intent.getLongExtra(Notifier.EXTRA_REPLY, -1L).takeIf { it >= 0 }?.let { vm.replyRequest.value = it }  // 알림의 「회신」
        if (intent.getBooleanExtra(Notifier.EXTRA_AGENT, false)) {              // 에이전트 알림을 눌렀다 — 그 세션으로
            vm.agentFromNotice(intent.getStringExtra(Notifier.EXTRA_AGENT_SID).orEmpty())
            vm.openAgent.value = true
        }
        val data = intent.data ?: return
        if (!data.scheme.equals("cooler", ignoreCase = true)) return
        if (data.host.equals("agent", ignoreCase = true)) vm.agentPair(data.toString()) else vm.pairWith(data.toString())
    }
}
