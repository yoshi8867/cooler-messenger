package com.yoshi0311.cooler.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

/**
 * 교시 시각 묶음 하나. 1교시가 start(자정부터 분)에 시작해 수업 cls 분, 쉬는 시간 brk 분.
 * 점심은 after 교시 바로 뒤에 lunch 분. 기본(8:10·50·10·60·4)이면 점심 12:00~13:00, 5교시 13:00 시작
 */
data class Bell(val name: String, val start: Int = 8 * 60 + 10, val cls: Int = 50, val brk: Int = 10, val lunch: Int = 60, val after: Int = 4) {
    /** 1~8교시의 (시작, 끝) — 자정부터 분 */
    fun times(): List<Pair<Int, Int>> {
        var t = start
        return (1..8).map { p -> (t to t + cls).also { t += cls + if (p == after) lunch else brk } }
    }
    val summary get() = "${hm(start)} 시작 · 수업 ${cls}분 · 쉬는 ${brk}분 · ${after}교시 뒤 점심 ${lunch}분"
}

fun hm(m: Int) = "%d:%02d".format(m / 60, m % 60)
private fun parseHm(s: String): Int? = Regex("""(\d{1,2})[:시 ]?(\d{2})""").matchEntire(s.trim())?.let { r ->
    val (h, m) = r.destructured; (h.toInt() * 60 + m.toInt()).takeIf { h.toInt() < 24 && m.toInt() < 60 }
}

/** 교시 시각 묶음들과 고른 것. prefs("settings")에 둔다 */
object Bells {
    private const val SETS = "bell_sets"
    private const val PICK = "bell_pick"
    val DEFAULT = Bell("기본 50분")
    /** 처음 깔았을 때 넣어 두는 묶음: 50분 · 40분 단축(5교시 11:30~12:10 뒤 점심, 6교시 13:10) */
    val FIRST = listOf(DEFAULT, Bell("단축 40분", cls = 40, after = 5))

    fun load(ctx: Context): Pair<List<Bell>, Int> {
        val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val list = runCatching {
            val a = JSONArray(p.getString(SETS, null)!!)
            (0 until a.length()).map { a.getJSONObject(it).run { Bell(getString("n"), getInt("s"), getInt("c"), getInt("b"), getInt("l"), optInt("a", 4)) } }
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: FIRST
        return list to p.getInt(PICK, 0).coerceIn(0, list.lastIndex)
    }

    fun save(ctx: Context, list: List<Bell>, pick: Int) {
        val a = JSONArray(list.map { JSONObject().put("n", it.name).put("s", it.start).put("c", it.cls).put("b", it.brk).put("l", it.lunch).put("a", it.after) })
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString(SETS, a.toString()).putInt(PICK, pick).apply()
    }
}

/** 교시 시각 고르기·만들기·고치기·지우기. 고르면 바로 저장되고 창이 닫힌다 */
@Composable
fun BellDialog(list: List<Bell>, pick: Int, onDismiss: () -> Unit, onSave: (List<Bell>, Int) -> Unit) {
    var editing by remember { mutableStateOf<Int?>(null) }          // 고치는 묶음 번호, -1 은 새것
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    editing?.let { i ->
        BellEditor(if (i >= 0) list[i] else list[pick].copy(name = ""), canDelete = i >= 0 && list.size > 1,
            onCancel = { editing = null },
            onDelete = { onSave(list.filterIndexed { j, _ -> j != i }, if (pick == i) 0 else if (pick > i) pick - 1 else pick); editing = null },
            onDone = { b -> if (i >= 0) onSave(list.mapIndexed { j, o -> if (j == i) b else o }, pick) else onSave(list + b, list.size); editing = null },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("교시 시각") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                list.forEachIndexed { i, b ->
                    Row(Modifier.fillMaxWidth().clickable { onSave(list, i); onDismiss() }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = i == pick, onClick = { onSave(list, i); onDismiss() })
                        Column(Modifier.weight(1f)) {
                            Text(b.name, fontSize = 15.sp)
                            Text(b.summary, color = sub, fontSize = 12.sp)
                        }
                        TextButton(onClick = { editing = i }) { Text("고치기") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { editing = -1 }) { Text("새로 만들기") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}

@Composable
private fun BellEditor(init: Bell, canDelete: Boolean, onCancel: () -> Unit, onDelete: () -> Unit, onDone: (Bell) -> Unit) {
    var name by remember { mutableStateOf(init.name) }
    var start by remember { mutableStateOf(hm(init.start)) }
    var cls by remember { mutableStateOf(init.cls.toString()) }
    var brk by remember { mutableStateOf(init.brk.toString()) }
    var lunch by remember { mutableStateOf(init.lunch.toString()) }
    var after by remember { mutableStateOf(init.after.toString()) }
    val num = { s: String -> s.trim().toIntOrNull()?.takeIf { it in 1..180 } }
    val b = parseHm(start)?.let { s -> num(cls)?.let { c -> num(brk)?.let { k -> num(lunch)?.let { l -> after.trim().toIntOrNull()?.takeIf { it in 1..7 }?.let { a -> Bell(name.trim(), s, c, k, l, a) } } } } }
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (init.name.isEmpty()) "새 교시 시각" else "교시 시각 고치기") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("이름 (예: 단축 40분)") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(start, { start = it }, label = { Text("1교시 시작") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(after, { after = it }, label = { Text("점심 앞 교시") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val n = KeyboardOptions(keyboardType = KeyboardType.Number)
                    OutlinedTextField(cls, { cls = it }, label = { Text("수업(분)") }, singleLine = true, keyboardOptions = n, modifier = Modifier.weight(1f))
                    OutlinedTextField(brk, { brk = it }, label = { Text("쉬는(분)") }, singleLine = true, keyboardOptions = n, modifier = Modifier.weight(1f))
                    OutlinedTextField(lunch, { lunch = it }, label = { Text("점심(분)") }, singleLine = true, keyboardOptions = n, modifier = Modifier.weight(1f))
                }
                // 미리 보기: 교시마다 시작~끝
                if (b != null) b.times().forEachIndexed { i, (s, e) ->
                    Row {
                        Text("${i + 1}교시", color = sub, fontSize = 13.sp, modifier = Modifier.width(48.dp))
                        Text("${hm(s)} ~ ${hm(e)}", fontSize = 13.sp)
                    }
                    if (i == b.after - 1) Text("점심 ${hm(e)} ~ ${hm(e + b.lunch)}", color = sub, fontSize = 12.sp, modifier = Modifier.padding(start = 48.dp))
                } else Text("시각은 8:10처럼, 분은 숫자로, 점심 앞 교시는 1~7로 넣어 주세요.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(onClick = { onDone(b!!) }, enabled = b != null && b.name.isNotEmpty()) { Text("저장") } },
        dismissButton = {
            Row {
                if (canDelete) TextButton(onClick = onDelete) { Text("지우기", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onCancel) { Text("취소") }
            }
        },
    )
}
