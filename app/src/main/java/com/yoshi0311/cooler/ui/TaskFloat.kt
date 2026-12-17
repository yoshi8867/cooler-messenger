package com.yoshi0311.cooler.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private val FloatBg = Color(0xE6222831)
private val FloatShape = RoundedCornerShape(12.dp)

/**
 * 화면 위에 떠 있는 대기열 표시: 지금 하는 일(돌아가는 표시 · 몇 건 중 몇 건 · 기다리는 수)과 보내지 못한 글.
 * 어느 화면에 있든 같은 자리(머리띠 바로 아래)에 뜬다. 할 일이 없으면 아무것도 그리지 않는다
 */
@Composable
fun TaskFloat(queue: TaskQueue, onRetry: (TaskQueue.Failed) -> Unit, modifier: Modifier = Modifier) {
    val running by queue.running.collectAsStateWithLifecycle()
    val waiting by queue.waiting.collectAsStateWithLifecycle()
    val failed by queue.failed.collectAsStateWithLifecycle()
    if (running == null && failed == null) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        running?.let { r ->
            Column(Modifier.shadow(6.dp, FloatShape).background(FloatBg, FloatShape).widthIn(min = 200.dp, max = 320.dp).padding(horizontal = 14.dp, vertical = 9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        r.label + (if (r.total > 0) (if (r.pct) "  ${r.done * 100 / r.total}%" else "  ${r.done}/${r.total}") else "") + (if (waiting > 0) "  · 대기 ${waiting}건" else ""),
                        color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (r.stoppable) Text(
                        "멈춤", color = Color(0xFFFFC66B), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 12.dp).clickable { queue.stopCurrent() }.padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
                if (r.total > 0) LinearProgressIndicator(
                    progress = { r.done.toFloat() / r.total }, color = Color.White, trackColor = Color.White.copy(alpha = 0.25f),
                    modifier = Modifier.padding(top = 7.dp).width(292.dp),
                )
            }
        }
        failed?.let { f ->
            Column(Modifier.shadow(6.dp, FloatShape).background(FloatBg, FloatShape).widthIn(min = 200.dp, max = 320.dp).padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text("보내지 못했습니다", color = Color(0xFFFF8A80), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(f.why, color = Color.White, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                Row(Modifier.padding(top = 6.dp)) {
                    Spacer(Modifier.weight(1f))
                    Text(
                        "닫기", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp,
                        modifier = Modifier.clickable { queue.clearFailed() }.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    Text(
                        "다시 쓰기", color = Color(0xFFFFC66B), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { onRetry(f) }.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}
