package com.yoshi0311.cooler.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yoshi0311.cooler.data.net.Person
import com.yoshi0311.cooler.data.net.Tag
import com.yoshi0311.cooler.data.net.TagStore

/** 태그 색: (배경, 글자). 파스텔 배경 + 같은 색상의 진한 글자 — people-notes 와 같은 10색 */
private val TagPalette = listOf(
    Color(0xFFFEE2E2) to Color(0xFF991B1B),
    Color(0xFFFFEDD5) to Color(0xFF9A3412),
    Color(0xFFFEF3C7) to Color(0xFF92400E),
    Color(0xFFECFCCB) to Color(0xFF3F6212),
    Color(0xFFDCFCE7) to Color(0xFF166534),
    Color(0xFFCCFBF1) to Color(0xFF115E59),
    Color(0xFFE0F2FE) to Color(0xFF075985),
    Color(0xFFE0E7FF) to Color(0xFF3730A3),
    Color(0xFFEDE9FE) to Color(0xFF5B21B6),
    Color(0xFFFCE7F3) to Color(0xFF9D174D),
)

private fun tagColors(name: String) = TagPalette[Math.floorMod(name.hashCode(), TagPalette.size)]

/**
 * 작은 스타디움 태그. [on] 이면 반전(진한 배경 + 연한 글자), [some] 이면 테두리(일부만 가짐).
 * [neutral] 은 회색 동작 칩(「＋ 태그」 같은 것)
 */
@Composable
fun TagPill(text: String, modifier: Modifier = Modifier, colorKey: String = text, on: Boolean = false, some: Boolean = false, neutral: Boolean = false, onClick: (() -> Unit)? = null) {
    val (bg, fg) = tagColors(colorKey)
    val back = if (neutral) MaterialTheme.colorScheme.surfaceVariant else if (on) fg else bg
    val ink = if (neutral) MaterialTheme.colorScheme.onSurfaceVariant else if (on) bg else fg
    Box(
        modifier.height(26.dp)
            .background(back, CircleShape)
            .then(if (some) Modifier.border(1.5.dp, fg, CircleShape) else Modifier)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1) }
}

/** 조직도에서 켠 태그로 거를 열쇠 묶음. 아무것도 안 켰으면 null(거르지 않음) */
fun tagFilter(tags: List<Tag>, sel: List<String>, mode: Int): Set<String>? {
    val on = tags.filter { it.name in sel }
    if (on.isEmpty()) return null
    return if (mode == TagStore.ALL) on.map { it.members }.reduce { a, b -> a intersect b } else on.flatMap { it.members }.toSet()
}

/** 칩을 눌렀을 때의 새 선택. 「1」(하나만)이면 다른 건 끈다 */
fun tagTapped(sel: List<String>, name: String, mode: Int): List<String> = when {
    name in sel -> sel - name
    mode == TagStore.ONE -> listOf(name)
    else -> sel + name
}

/**
 * 조직도 검색 줄 위의 태그 줄: 방식 버튼(1 → ∨ → ∧) · 태그 칩 · ✎ · ＋.
 * [all] 이 있으면(고르는 중이고 태그로 걸렀을 때) 오른쪽 끝에 그 글자의 「모두 선택」 버튼
 */
@Composable
fun TagBar(
    tags: List<Tag>, sel: List<String>, mode: Int, editing: Boolean,
    onTap: (String) -> Unit, onMode: () -> Unit, onEdit: () -> Unit, onAdd: () -> Unit,
    all: String? = null, onAll: () -> Unit = {},
) {
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (tags.isNotEmpty()) Box(
                Modifier.height(26.dp).width(30.dp).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp)).clickable(onClick = onMode),
                contentAlignment = Alignment.Center,
            ) { Text(when (mode) { TagStore.ANY -> "∨"; TagStore.ALL -> "∧"; else -> "1" }, color = sub, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
            tags.forEach { t -> TagPill(t.name, on = !editing && t.name in sel, some = editing) { onTap(t.name) } }
            if (tags.isNotEmpty()) TagPill(if (editing) "완료" else "✎", neutral = true, onClick = onEdit)
            TagPill(if (tags.isEmpty()) "＋ 태그" else "＋", neutral = true, onClick = onAdd)
        }
        if (all != null) Text(
            all, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 6.dp).background(HeaderBlueDeep, RoundedCornerShape(6.dp)).clickable(onClick = onAll).padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

/** 태그 이름 쓰기(새로 만들기·이름 바꾸기). [onSave] 가 false 면 이미 있는 이름. [onDelete] 가 있으면 삭제 버튼 */
@Composable
fun TagNameDialog(title: String, init: String = "", onDismiss: () -> Unit, onSave: (String) -> Boolean, onDelete: (() -> Unit)? = null) {
    var text by remember { mutableStateOf(init) }
    var taken by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
    if (asking && onDelete != null) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("「$init」 태그를 지울까요?") },
            text = { Text("교사들에게 붙은 이 태그도 함께 사라집니다.") },
            confirmButton = { TextButton(onClick = { onDelete(); onDismiss() }) { Text("삭제") } },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("닫기") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                text, { text = it.replace("\n", ""); taken = false }, singleLine = true, modifier = Modifier.focusRequester(fr),
                isError = taken, supportingText = if (taken) ({ Text("이미 있는 이름입니다") }) else null,
            )
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { if (onSave(text)) onDismiss() else taken = true }) { Text("저장") } },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = { asking = true }) { Text("삭제", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text("닫기") }
            }
        },
    )
}

/** [people] 에게 태그를 붙이고 떼는 바텀시트. 칩: 모두 가짐(켜짐) · 일부(테두리) · 없음 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TagAssignSheet(vm: AppViewModel, people: List<Person>, onDismiss: () -> Unit) {
    val tags by vm.tags.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            Text(if (people.size == 1) "${people[0].name} 태그" else "${people.size}명 태그", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("눌러서 붙이고 뗍니다", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp, bottom = 12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                tags.forEach { t ->
                    val n = people.count { vm.tagKey(it) in t.members }
                    TagPill(t.name, on = n == people.size, some = n in 1 until people.size) { vm.setTag(t.name, people, on = n != people.size) }
                }
                TagPill("＋ 새 태그", neutral = true) { adding = true }
            }
        }
    }
    if (adding) TagNameDialog("새 태그", onDismiss = { adding = false }, onSave = { name -> vm.addTag(name).also { if (it) vm.setTag(name.trim(), people, on = true) } })
}
