package com.yoshi0311.cooler.data

import android.content.Context
import android.net.Uri
import com.yoshi0311.cooler.data.net.OrgStore
import com.yoshi0311.cooler.data.net.Person
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

/** 한 사람의 연락처 한 줄: 개인 번호·내선·업무분장. 「확인 필요」(동명이인)로 남는 것도 이 모양이다 */
data class PendingContact(val name: String, val phone: String = "", val ext: String = "", val duty: String = "") {
    /** 빈 칸은 전에 넣어 둔 값을 남긴다 */
    fun over(old: PendingContact?) = if (old == null) this else copy(phone = phone.ifBlank { old.phone }, ext = ext.ifBlank { old.ext }, duty = duty.ifBlank { old.duty })
    val summary get() = listOf(phone, if (ext.isBlank()) "" else "내선 $ext", duty).filter { it.isNotBlank() }.joinToString(" · ")
}

class ContactMatch(val attached: Map<String, PendingContact>, val pending: List<PendingContact>, val skipped: Int)

private const val CSV_MAX = 5_000_000       // zip 폭탄 막이: CSV 하나에 5MB 까지만 읽는다

/** CSV 한 장 → 줄마다 (헤더 → 값). BOM·따옴표("" 는 따옴표 하나)·따옴표 안 줄바꿈을 읽는다 */
fun parseCsv(text: String): List<Map<String, String>> {
    val rows = ArrayList<List<String>>()
    var row = ArrayList<String>()
    val cell = StringBuilder()
    var quoted = false
    val s = text.removePrefix("﻿")
    var i = 0
    while (i < s.length) {
        val c = s[i]
        when {
            quoted && c == '"' && s.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
            c == '"' -> quoted = !quoted
            !quoted && c == ',' -> { row.add(cell.toString()); cell.clear() }
            !quoted && (c == '\n' || c == '\r') -> {
                if (c == '\r' && s.getOrNull(i + 1) == '\n') i++
                row.add(cell.toString()); cell.clear(); rows.add(row); row = ArrayList()
            }
            else -> cell.append(c)
        }
        i++
    }
    if (cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString()); rows.add(row) }
    val head = rows.firstOrNull()?.map { it.trim().lowercase() } ?: return emptyList()
    return rows.drop(1).filter { r -> r.any { it.isNotBlank() } }.map { r -> head.withIndex().associate { (j, h) -> h to r.getOrElse(j) { "" }.trim() } }
}

private val NAME_COLS = listOf("name", "이름", "성명")
private val PHONE_COLS = listOf("phone", "전화", "연락처", "휴대폰", "휴대전화", "전화번호")
private val EXT_COLS = listOf("ext", "내선", "내선번호")
private val DUTY_COLS = listOf("duty", "업무", "업무분장", "담당업무")

/** CSV 줄들에서 연락처. 이름이 없거나 번호·내선·업무가 모두 빈 줄은 버린다 (형식 설명: docs/prompts/contacts-zip.md) */
fun contactRows(rows: List<Map<String, String>>): List<PendingContact> = rows.mapNotNull { r ->
    fun col(names: List<String>) = names.firstNotNullOfOrNull { r[it]?.takeIf(String::isNotBlank) }.orEmpty()
    PendingContact(col(NAME_COLS), col(PHONE_COLS), col(EXT_COLS), col(DUTY_COLS)).takeIf { it.name.isNotEmpty() && it.summary.isNotEmpty() }
}

/**
 * zip 에서 연락처. 「로그」 앱이 내보낸 zip 이면 teachers.csv 만 본다(students.csv 에도 name·phone 이 있다).
 * 없으면 이름·번호 열이 있는 CSV 를 모두 본다.
 */
fun readContactsZip(stream: InputStream, onPrefix: (String) -> Unit = {}): List<PendingContact> {
    val teachers = ArrayList<PendingContact>()
    val others = ArrayList<PendingContact>()
    ZipInputStream(stream).use { zip ->
        while (true) {
            val e = zip.nextEntry ?: break
            // prefix.txt: 내선 앞 번호(학교 공통) 한 줄. 있으면 설정의 그 칸을 채운다
            if (!e.isDirectory && e.name.substringAfterLast('/').equals("prefix.txt", ignoreCase = true)) {
                String(zip.readNBytesCompat(100), Charsets.UTF_8).removePrefix("﻿").trim().lineSequence().firstOrNull()?.trim()?.takeIf { it.isNotEmpty() && it.length <= 20 }?.let(onPrefix)
                continue
            }
            if (e.isDirectory || !e.name.endsWith(".csv", ignoreCase = true)) continue
            val bytes = zip.readNBytesCompat(CSV_MAX)
            val found = contactRows(parseCsv(String(bytes, Charsets.UTF_8)))
            if (e.name.substringAfterLast('/').equals("teachers.csv", ignoreCase = true)) teachers += found else others += found
        }
    }
    return teachers.ifEmpty { others }
}

private fun InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (out.size() < max) {
        val n = read(buf, 0, minOf(buf.size, max - out.size()))
        if (n <= 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

/**
 * 성명이 같으면 붙인다. 조직도에 그 이름이 한 명이고 파일에도 한 번이면 바로,
 * 어느 쪽이든 둘 이상(동명이인)이면 「확인 필요」로 남기고, 조직도에 없는 이름은 건너뛴다.
 */
fun matchContacts(rows: List<PendingContact>, people: List<Person>): ContactMatch {
    val byName = people.distinctBy { it.id }.groupBy { it.name }
    val times = rows.groupingBy { it.name }.eachCount()
    val attached = LinkedHashMap<String, PendingContact>()
    val pending = ArrayList<PendingContact>()
    var skipped = 0
    for (c in rows) {
        val who = byName[c.name]
        when {
            who == null -> skipped++
            who.size == 1 && times[c.name] == 1 -> attached[who[0].id] = c
            else -> pending += c
        }
    }
    return ContactMatch(attached, pending.distinct(), skipped)
}

/** 교사 연락처(개인 번호·내선·업무분장)와 내선 앞 번호. 폰 안 파일 하나에만 둔다(백업은 통째로 꺼 두었다 — data_extraction_rules.xml) */
@Singleton
class ContactStore @Inject constructor(@ApplicationContext private val ctx: Context, private val org: OrgStore) {
    private val file = File(ctx.filesDir, "contacts.json")
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val saved = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())

    private fun JSONObject.contact() = PendingContact(optString("name"), optString("phone"), optString("ext"), optString("duty"))
    private fun PendingContact.json() = JSONObject().put("name", name).put("phone", phone).put("ext", ext).put("duty", duty)

    private val _contacts = MutableStateFlow(
        saved.optJSONObject("contacts")?.let { o -> o.keys().asSequence().associateWith { o.getJSONObject(it).contact() } } ?: emptyMap()
    )
    /** [Person.id] → 그 사람 연락처 */
    val contacts: StateFlow<Map<String, PendingContact>> = _contacts

    private val _pending = MutableStateFlow(
        saved.optJSONArray("pending")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { it.contact() } } ?: emptyList()
    )
    val pending: StateFlow<List<PendingContact>> = _pending

    private val _prefix = MutableStateFlow(p.getString(PREFIX, "")!!)
    /** 내선 앞에 붙여 직통번호를 만드는 번호(학교 공통). 예: 02-799- */
    val prefix: StateFlow<String> = _prefix

    private val _ttNames = MutableStateFlow(runCatching { JSONObject(p.getString(TT_NAMES, "{}")!!) }.getOrDefault(JSONObject()).let { o -> o.keys().asSequence().associateWith { o.optString(it) } })
    /** 시간표의 동명이인 고르기: [Person.id] → 컴시간에 적힌 이름(「홍길동(수학)」). 한 번 고르면 여기 남는다 */
    val ttNames: StateFlow<Map<String, String>> = _ttNames

    /** name 이 null 이면 고른 것을 지운다(다음에 다시 묻는다) */
    fun setTtName(id: String, name: String?) {
        _ttNames.value = if (name == null) _ttNames.value - id else _ttNames.value + (id to name)
        p.edit().putString(TT_NAMES, JSONObject(_ttNames.value).toString()).apply()
    }

    fun setPrefix(text: String) {
        _prefix.value = text
        p.edit().putString(PREFIX, text).apply()
    }

    private fun people() = org.groups.value.flatMap { it.people }.distinctBy { it.id }

    /** 그 이름의 조직도 사람들(동명이인 후보) */
    fun candidates(name: String): List<Person> = people().filter { it.name == name }

    /** zip 을 읽어 붙인다. 돌려주는 것은 화면에 보일 한 줄 */
    suspend fun importFrom(uri: Uri): String = withContext(Dispatchers.IO) {
        val people = people()
        if (people.isEmpty()) return@withContext "조직도를 먼저 받아 주세요 (PC와 연결되면 받아 옵니다)"
        val rows = runCatching { ctx.contentResolver.openInputStream(uri)!!.use { readContactsZip(it) { p -> setPrefix(p) } } }.getOrElse { return@withContext "zip을 읽지 못했습니다" }
        if (rows.isEmpty()) return@withContext "zip에서 이름과 번호·내선·업무가 든 CSV를 찾지 못했습니다"
        val m = matchContacts(rows, people)
        _contacts.value = _contacts.value + m.attached.mapValues { (id, c) -> c.over(_contacts.value[id]) }
        _pending.value = m.pending
        save()
        "연락처 ${m.attached.size}명 등록 · 확인 필요 ${m.pending.size}명 · 건너뜀 ${m.skipped}명"
    }

    /** 「확인 필요」 하나를 끝낸다. who 가 null 이면 버린다 */
    fun resolve(c: PendingContact, who: Person?) {
        if (who != null) _contacts.value = _contacts.value + (who.id to c.over(_contacts.value[who.id]))
        _pending.value = _pending.value - c
        save()
    }

    fun clear() {
        _contacts.value = emptyMap()
        _pending.value = emptyList()
        file.delete()
    }

    private fun save() {
        val o = JSONObject().put("contacts", JSONObject(_contacts.value.mapValues { it.value.json() }))
            .put("pending", JSONArray(_pending.value.map { it.json() }))
        runCatching { file.writeText(o.toString()) }
    }

    private companion object { const val PREFIX = "ext_prefix"; const val TT_NAMES = "tt_names" }
}
