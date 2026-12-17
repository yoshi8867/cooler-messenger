package com.yoshi0311.cooler.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Switch
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.clickable
import com.yoshi0311.cooler.data.PendingContact
import com.yoshi0311.cooler.data.net.ConnState

@Composable
fun SettingsScreen(vm: SettingsViewModel, appVm: AppViewModel, ttVm: TimetableViewModel, agentVm: AgentViewModel, state: ConnState) {
    val url by appVm.serverUrl.collectAsStateWithLifecycle()
    val total by vm.total.collectAsStateWithLifecycle()
    // 링크에는 열쇠가 들어 있어 화면을 떠나면 남기지 않는다(rememberSaveable 을 쓰지 않음)
    var link by remember { mutableStateOf("") }
    var askClear by remember { mutableStateOf(false) }
    var askUnpair by remember { mutableStateOf(false) }
    var askAgUnpair by remember { mutableStateOf(false) }
    val agPaired by agentVm.paired.collectAsStateWithLifecycle()
    val phones by vm.contactInfo.collectAsStateWithLifecycle()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val pending by vm.contactPending.collectAsStateWithLifecycle()
    val prefix by vm.extPrefix.collectAsStateWithLifecycle()
    var asking by remember { mutableStateOf<PendingContact?>(null) }
    val ttNames by ttVm.ttNames.collectAsStateWithLifecycle()
    var askClearContacts by remember { mutableStateOf(false) }
    val updating by vm.updating.collectAsStateWithLifecycle()
    val newRelease by vm.newRelease.collectAsStateWithLifecycle()
    val pickZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.importContacts(uri) }
    val saveData = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> if (uri != null) vm.exportData(uri) }
    var importUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val openData = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> importUri = uri }
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    val keepAlive by vm.keepAlive.collectAsStateWithLifecycle()
    val showTitle by vm.showTitle.collectAsStateWithLifecycle()
    // 인증서 암호 입력 칸도 화면을 떠나면 남기지 않는다
    var neisPw by remember { mutableStateOf("") }
    var askClearNeisPw by remember { mutableStateOf(false) }
    val neisHasPw by vm.neisHasPw.collectAsStateWithLifecycle()
    val neisAnswer by vm.neisAnswer.collectAsStateWithLifecycle()
    val neisLog by vm.neisLog.collectAsStateWithLifecycle()
    val neisDay by vm.neisDay.collectAsStateWithLifecycle()
    val neisRunning by vm.neisRunning.collectAsStateWithLifecycle()
    val neisError by vm.neisError.collectAsStateWithLifecycle()
    val neisHours by vm.neisHours.collectAsStateWithLifecycle()
    var hoursText by remember(neisHours) { mutableStateOf(neisHours) }
    val neisSched by vm.neisSched.collectAsStateWithLifecycle()
    var schedHours by remember(neisSched) { mutableStateOf(neisSched.text) }
    var schedEvery by remember(neisSched) { mutableStateOf(neisSched.every.toString()) }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.setKeepAlive(true)
        if (!granted) vm.notify("알림 권한이 꺼져 있어 연결만 유지합니다. 폰 설정에서 알림을 허용해 주세요")
    }

    Column(Modifier.fillMaxSize().keyboardPadding()) {
        HeaderBar { HeaderTitle("설정") }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Section("연결 상태")
            Text(state.sentence(), color = MaterialTheme.colorScheme.onSurface)
            Text("중계 서버  " + (url ?: "(없음)"), color = sub, fontSize = 13.sp)
            Text(if (keepAlive) "앱을 닫아도 연결을 유지합니다." else "앱이 화면에 있을 때만 연결합니다.", color = sub, fontSize = 13.sp)

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Section("알림")
            SwitchRow("새 메시지 알림 (연결 유지)", keepAlive) { on ->
                if (on && Build.VERSION.SDK_INT >= 33) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.setKeepAlive(on)
            }
            SwitchRow("알림에 제목 보이기", showTitle, enabled = keepAlive) { vm.setShowTitle(it) }
            Text("켜 두면 「꿀메신저 — PC 연결됨」 표시가 알림창과 상태표시줄에 늘 떠 있습니다(안드로이드가 연결 유지 앱에 붙이는 표시). 아래 버튼으로 들어가 그 알림을 끄면 표시만 사라지고 새 메시지 알림은 그대로 옵니다.", color = sub, fontSize = 13.sp)
            OutlinedButton(enabled = keepAlive, onClick = {
                runCatching {
                    ctx.startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                            .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, vm.linkChannel)
                    )
                }
            }) { Text("상주 표시 숨기기 (폰 설정 열기)") }
            Text("화면을 오래 꺼 두었을 때 알림이 늦으면 폰 설정 → 배터리에서 이 앱을 '제한 없음'으로 바꿔 주세요.", color = sub, fontSize = 13.sp)

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Section("색")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Accent.entries.forEach { a ->
                    val on = a == accent
                    androidx.compose.foundation.layout.Box(
                        Modifier.size(if (on) 48.dp else 40.dp)
                            .then(if (on) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, androidx.compose.foundation.shape.RoundedCornerShape(8.dp)) else Modifier)
                            .padding(if (on) 5.dp else 0.dp)
                            .background(a.main, androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                            .clickable { saveAccent(ctx, a) },
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Section("PC와 연동")
            Text("PC가 보여 주는 QR을 카메라로 찍으면 바로 연동됩니다. 링크(cooler://pair?…)를 복사해 아래에 붙여 넣어도 됩니다.", color = sub, fontSize = 13.sp)
            OutlinedTextField(
                value = link, onValueChange = { link = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("cooler://pair?u=…&k=…") },
            )
            Button(onClick = { if (appVm.pairWith(link)) link = "" }, enabled = link.isNotBlank()) { Text("연동") }
            OutlinedButton(onClick = { askUnpair = true }, enabled = url != null) { Text("연동 해제") }
            if (agPaired) OutlinedButton(onClick = { askAgUnpair = true }) { Text("에이전트 연동 해제") }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Section("나이스 복무")
            Text("PC가 나이스에서 오늘 교직원 복무(출장·조퇴 등)를 받아 옵니다. 업무포털 인증서 로그인이 필요할 때만 PC가 이 폰에 인증서 암호를 묻고, 폰은 연동 열쇠로 암호화해 보냅니다. 암호는 이 폰에만(안드로이드 키스토어로 암호화해) 두며 PC에는 남지 않습니다. 화면을 꺼 둔 동안에도 답하려면 위의 「새 메시지 알림 (연결 유지)」를 켜 두세요.", color = sub, fontSize = 13.sp)
            Text("인증서 암호: " + if (neisHasPw) "저장됨" else "없음", color = MaterialTheme.colorScheme.onSurface)
            OutlinedTextField(
                value = neisPw, onValueChange = { neisPw = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text(if (neisHasPw) "새 암호로 바꾸기" else "인증서 암호") },
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false,
                ),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.saveNeisPw(neisPw); neisPw = "" }, enabled = neisPw.isNotEmpty()) { Text("저장") }
                OutlinedButton(onClick = { askClearNeisPw = true }, enabled = neisHasPw) { Text("암호 지우기") }
            }
            SwitchRow("PC가 물으면 암호 주기", neisAnswer) { vm.setNeisAnswer(it) }
            Button(onClick = { vm.refreshNeis() }, enabled = state == ConnState.Ready && !neisRunning) {
                Text(if (neisRunning) "PC가 받는 중…" else "복무 새로 받기")
            }
            neisDay?.let { d ->
                Text("마지막으로 받은 것: ${d.date.drop(4).chunked(2).joinToString("/")} 복무 ${d.items.size}건 (${d.at.replace('T', ' ').drop(5).take(11)} 받음)", color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
            }
            neisError?.let { Text("받지 못함: $it", color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            Text("조직도에는 오늘 복무를 이름 옆에 「병조퇴 15:00~」「지각 ~10:00」「출장 13:30~」「연가 ~12/19」처럼 보입니다. 퇴근까지면 「15:00~」, 출근부터면 「~10:00」으로 적는데, 그 기준이 아래 근무 시간입니다.", color = sub, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = hoursText, onValueChange = { hoursText = it }, singleLine = true, modifier = Modifier.weight(1f),
                    label = { Text("근무 시간") }, placeholder = { Text(com.yoshi0311.cooler.data.net.Duty.DEFAULT_HOURS) },
                )
                Button(onClick = { if (!vm.setNeisHours(hoursText)) hoursText = neisHours }, enabled = hoursText.trim() != neisHours) { Text("저장") }
            }
            Text("자동 받기: 켜 두면 PC가 평일 아래 시간 동안 정한 주기마다 복무를 받습니다. 토·일은 쉬고, 금요일 마지막 회차에 주말치를 미리 받아 둡니다. 인증서 로그인이 풀려 있으면 그때마다 이 폰에 암호를 묻습니다.", color = sub, fontSize = 13.sp)
            SwitchRow("복무 자동 받기", neisSched.on) { vm.setNeisSched(it, neisSched.text, neisSched.every.toString()) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = schedHours, onValueChange = { schedHours = it }, singleLine = true, modifier = Modifier.weight(1.6f),
                    label = { Text("받는 시간") }, placeholder = { Text("07:00~16:00") }, enabled = neisSched.on,
                )
                OutlinedTextField(
                    value = schedEvery, onValueChange = { schedEvery = it.filter(Char::isDigit).take(3) }, singleLine = true,
                    modifier = Modifier.weight(1f), label = { Text("주기(분)") }, enabled = neisSched.on,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                )
                Button(
                    onClick = { if (!vm.setNeisSched(true, schedHours, schedEvery)) { schedHours = neisSched.text; schedEvery = neisSched.every.toString() } },
                    enabled = neisSched.on && (schedHours.trim() != neisSched.text || schedEvery != neisSched.every.toString()),
                ) { Text("저장") }
            }
            if (neisLog.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("암호 물음 기록", color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.clearNeisLog() }) { Text("기록 지우기") }
                }
                neisLog.take(10).forEach { Text(it, color = sub, fontSize = 12.sp) }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Section("교사 연락처")
            Text("성명·개인 연락처·내선번호·업무분장이 든 CSV를 묶은 zip에서 읽어, 조직도의 같은 이름에 붙입니다(「로그」 앱이 내보낸 zip도 됩니다). 이름이 같은 사람이 여럿이면 아래에서 직접 고릅니다. 이 폰 안에만 둡니다.", color = sub, fontSize = 13.sp)
            Text("등록 ${phones.size}명" + if (pending.isEmpty()) "" else " · 확인 필요 ${pending.size}명", color = MaterialTheme.colorScheme.onSurface)
            pending.forEach { c ->
                Text(
                    "${c.name}  ${c.summary}  — 누구인지 고르기 ›", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp,
                    modifier = Modifier.fillMaxWidth().clickable { asking = c }.padding(vertical = 6.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { pickZip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }) { Text("zip에서 가져오기") }
                OutlinedButton(onClick = { askClearContacts = true }, enabled = phones.isNotEmpty() || pending.isNotEmpty()) { Text("모두 지우기") }
            }
            // zip 을 어떻게 만드는지 AI 에게 줄 글. 원본은 docs/prompts/contacts-zip.md (assets 로 함께 묶인다)
            OutlinedButton(onClick = {
                val text = ctx.assets.open("contacts-zip.md").bufferedReader().use { it.readText() }
                ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("zip 구성 요령", text))
                vm.notify("복사했습니다. AI에게 붙여 넣고 교직원 명단을 함께 주세요")
            }) { Text("zip 구성 요령 복사 (AI에게 줄 글)") }
            OutlinedTextField(
                value = prefix, onValueChange = { vm.setExtPrefix(it.take(20)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text("내선 앞 번호 (학교 공통)") }, placeholder = { Text("예: 02-000-0") },
                supportingText = { Text("이 번호 뒤에 내선번호를 붙여 겁니다. zip에 prefix.txt가 있으면 저절로 채워집니다.") },
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Section("시간표 — 동명이인")
            Text("컴시간에 같은 이름이 여럿인 사람(예: 홍길동(수학)·홍길동(지리))의 시간표를 열면 누구인지 묻는 창이 뜹니다. 거기서 고른 것이 여기에 적힙니다. 지우면 다음에 다시 묻습니다.", color = sub, fontSize = 13.sp)
            if (ttNames.isEmpty()) Text("아직 고른 적이 없습니다. 여기서 따로 정할 것은 없습니다.", color = MaterialTheme.colorScheme.onSurface)
            ttNames.forEach { (id, name) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(id.replace("|", " · ") + "  →  " + name, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { ttVm.setTtName(id, null) }) { Text("지우기") }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Section("저장된 메시지")
            Text("폰에 받은·보낸 메시지 ${total}통이 저장되어 있습니다.", color = MaterialTheme.colorScheme.onSurface)
            OutlinedButton(onClick = { askClear = true }, enabled = total > 0) { Text("받은·보낸 메시지 모두 지우기") }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Section("앱 업데이트")
            Text("지금 판 ${com.yoshi0311.cooler.BuildConfig.VERSION_NAME}. 누를 때만 GitHub에서 새 판을 찾습니다. 덮어 까므로 연동·메시지·설정은 그대로 남습니다.", color = sub, fontSize = 13.sp)
            OutlinedButton(onClick = { vm.checkUpdate() }, enabled = !updating) { Text(if (updating) "확인하는 중…" else "앱 업데이트") }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Section("자료 옮기기")
            Text("저장된 메시지·읽음·별표·설정·연락처·조직도·시간표를 zip 하나로 내보내고 들여옵니다. 열쇠는 담지 않으므로 새 폰에서는 PC와 다시 연동해야 합니다. zip은 암호화되지 않아 메시지 본문과 연락처가 그대로 들어 있습니다 — 클라우드나 메신저에 올리지 말고 직접 옮겨 주세요.", color = sub, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { saveData.launch("꿀메신저-자료.zip") }) { Text("내보내기") }
                OutlinedButton(onClick = { openData.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }) { Text("들여오기") }
            }
        }
    }

    if (askClear) {
        ConfirmDialog(
            title = "모두 지울까요?",
            text = "폰에 저장된 받은·보낸 메시지 ${total}통과 읽음·별표 표시를 지웁니다. PC의 쿨메신저에 있는 메시지는 지워지지 않으며, 다시 연결하면 최근 것을 새로 받습니다.",
            confirm = "지우기", onConfirm = { askClear = false; vm.clearAll() },
            onDismiss = { askClear = false },
        )
    }
    asking?.let { c ->
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text("${c.name}  ${c.summary}") },
            text = {
                Column {
                    Text("누구 것인가요?", color = sub, fontSize = 13.sp)
                    vm.contactCandidates(c.name).forEach { p ->
                        Text(
                            listOf(p.dept, p.role, p.tail).filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { p.name },
                            modifier = Modifier.fillMaxWidth().clickable { vm.resolveContact(c, p); asking = null }.padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.resolveContact(c, null); asking = null }) { Text("버리기") } },
            dismissButton = { TextButton(onClick = { asking = null }) { Text("나중에") } },
        )
    }
    if (askClearContacts) {
        ConfirmDialog(
            title = "연락처를 모두 지울까요?",
            text = "등록한 연락처 ${phones.size}명과 확인 필요 ${pending.size}명을 이 폰에서 지웁니다. 내선 앞 번호는 남습니다.",
            confirm = "지우기", onConfirm = { askClearContacts = false; vm.clearContacts() },
            onDismiss = { askClearContacts = false },
        )
    }
    newRelease?.let { r ->
        ConfirmDialog(
            title = "새 판 ${r.name}",
            text = r.notes.ifBlank { "고친 것 설명이 없습니다." } + (r.sizeText?.let { "\n\n받을 크기: $it" } ?: "") + "\n\n받아서 서명을 확인한 뒤 설치 화면을 띄웁니다.",
            confirm = "받아서 설치", onConfirm = { vm.installUpdate(r) },
            onDismiss = { vm.newRelease.value = null }, dismiss = "나중에",
        )
    }
    importUri?.let { uri ->
        ConfirmDialog(
            title = "자료를 들여올까요?",
            text = "지금 폰에 있는 메시지·설정·연락처를 zip의 것으로 바꾸고 앱을 다시 켭니다. 연동(열쇠)은 그대로입니다.",
            confirm = "들여오기", onConfirm = { importUri = null; vm.importData(uri) },
            onDismiss = { importUri = null },
        )
    }
    if (askClearNeisPw) {
        ConfirmDialog(
            title = "인증서 암호를 지울까요?",
            text = "이 폰에 저장한 인증서 암호를 지웁니다. 그 뒤로는 PC가 업무포털에 다시 로그인해야 할 때 복무를 받지 못합니다(로그인이 살아 있는 동안은 받습니다).",
            confirm = "지우기", onConfirm = { askClearNeisPw = false; vm.clearNeisPw() },
            onDismiss = { askClearNeisPw = false },
        )
    }
    if (askAgUnpair) {
        ConfirmDialog(
            title = "에이전트 연동을 해제할까요?",
            text = "이 폰에서 에이전트 열쇠를 지웁니다. 쪽지 연동과 PC의 세션은 그대로 남습니다. 다시 쓰려면 PC의 「에이전트 연동…」 QR로 다시 연동해야 합니다.",
            confirm = "에이전트 연동 해제", onConfirm = { askAgUnpair = false; agentVm.unpair() },
            onDismiss = { askAgUnpair = false },
        )
    }
    if (askUnpair) {
        ConfirmDialog(
            title = "연동을 해제할까요?",
            text = "이 폰에서 중계 서버 주소와 열쇠를 지웁니다. 저장된 메시지는 남습니다. 다시 쓰려면 PC의 연동 QR·링크로 다시 연동해야 합니다.",
            confirm = "연동 해제", onConfirm = { askUnpair = false; appVm.unpair() },
            onDismiss = { askUnpair = false },
        )
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun Section(title: String) {
    Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface)
}
