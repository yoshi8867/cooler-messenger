package com.yoshi0311.cooler.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import java.time.LocalDate
import java.time.YearMonth

/** 목록의 기간 글자(`yyyy/MM/dd` — 쪽지의 날짜 글자와 같은 꼴이라 그대로 견줄 수 있다) */
fun LocalDate.dayText(): String = "%04d/%02d/%02d".format(year, monthValue, dayOfMonth)

fun dayOf(text: String): LocalDate? = runCatching { LocalDate.of(text.substring(0, 4).toInt(), text.substring(5, 7).toInt(), text.substring(8, 10).toInt()) }.getOrNull()

/** 기간 고르기: 시작 달력과 끝 달력을 한 창에 함께 둔다. 한쪽만 골라도 된다(그 날부터 / 그 날까지) */
@Composable
fun PeriodDialog(from: LocalDate?, to: LocalDate?, onDismiss: () -> Unit, onApply: (LocalDate?, LocalDate?) -> Unit) {
    var a by remember { mutableStateOf(from) }
    var b by remember { mutableStateOf(to) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp)) {
                Text("기간", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                MiniCalendar("시작", a) { a = if (a == it) null else it }
                HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outline)
                MiniCalendar("끝", b) { b = if (b == it) null else it }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onApply(null, null) }) { Text("기간 없애기") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("취소") }
                    TextButton(onClick = {
                        val x = a
                        val y = b
                        if (x != null && y != null && x > y) onApply(y, x) else onApply(x, y)      // 거꾸로 골랐으면 바꿔 준다
                    }) { Text("적용") }
                }
            }
        }
    }
}

private val DAYS = listOf("일", "월", "화", "수", "목", "금", "토")

/** 한 달 달력. 고른 날을 다시 누르면 풀린다 */
@Composable
private fun MiniCalendar(label: String, picked: LocalDate?, onPick: (LocalDate) -> Unit) {
    var month by remember { mutableStateOf(YearMonth.from(picked ?: LocalDate.now())) }
    val today = remember { LocalDate.now() }
    val ink = MaterialTheme.colorScheme.onSurface
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Column {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label + "  " + (picked?.dayText() ?: "고르지 않음"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (picked != null) HeaderBlueDeep else soft, modifier = Modifier.weight(1f))
            Text("◀", color = soft, fontSize = 14.sp, modifier = Modifier.clickable { month = month.minusMonths(1) }.padding(horizontal = 10.dp, vertical = 6.dp))
            Text("${month.year}년 ${month.monthValue}월", color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text("▶", color = soft, fontSize = 14.sp, modifier = Modifier.clickable { month = month.plusMonths(1) }.padding(horizontal = 10.dp, vertical = 6.dp))
        }
        Row(Modifier.fillMaxWidth()) {
            DAYS.forEachIndexed { i, d -> Text(d, Modifier.weight(1f), color = if (i == 0) Color(0xFFD83A2C) else soft, fontSize = 11.sp, textAlign = TextAlign.Center) }
        }
        val lead = month.atDay(1).dayOfWeek.value % 7            // 일요일이 첫 칸
        for (week in 0 until 6) {
            Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
                for (col in 0 until 7) {
                    val n = week * 7 + col - lead + 1
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        if (n in 1..month.lengthOfMonth()) {
                            val day = month.atDay(n)
                            val on = day == picked
                            Box(
                                Modifier.size(30.dp).background(if (on) HeaderBlue else Color.Transparent, CircleShape).clickable { onPick(day) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "$n", fontSize = 13.sp,
                                    color = if (on) Color.White else if (col == 0) Color(0xFFD83A2C) else ink,
                                    fontWeight = if (on || day == today) FontWeight.Bold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
