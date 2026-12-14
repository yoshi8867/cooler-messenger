package com.yoshi0311.cooler.data.net

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** PC 의 폴더 하나(fx_ls·fx_find). dir = 그것이 든 폴더(기본 폴더에서 본 상대 경로), m = 고친 때(밀리초) */
data class FxDir(val dir: String, val name: String, val m: Long) {
    val path get() = if (dir.isEmpty()) name else "$dir/$name"
}

/** PC 의 파일 하나. size 는 바이트 */
data class FxFile(val dir: String, val name: String, val size: Long, val m: Long) {
    /** 받기 상태·받은 기록의 열쇠 — 같은 자리의 같은 파일(크기·고친 때까지)이면 같다 */
    val id get() = "$dir/$name|$size|$m"
    val ext get() = name.substringAfterLast('.', "").lowercase()
}

/** 폴더 목록 또는 찾은 결과. cut = PC 가 다 싣지 못했다(너무 많다·찾기 시간 초과) */
data class FxListing(val dirs: List<FxDir>, val files: List<FxFile>, val cut: Boolean)

/**
 * 「PC 파일」 화면의 바탕: PC 의 에이전트 기본 폴더를 둘러보고 파일을 폰으로 받는다(docs/protocol.md 「PC 파일 탐색」).
 * 에이전트 속봉투([AgentLink.call])로 말하므로 에이전트 잠금이 풀려 있어야 한다.
 * 받기는 한 번에 하나씩 차례로(고른 여럿도 줄 서서). 받는 중인 것은 캐시의 .part 에 쌓아 끊겨도 이어 받고,
 * 다 받으면 SHA-256 을 맞춰 보고 「다운로드/Cooler」에 넣는다.
 */
@Singleton
class PcFiles @Inject constructor(
    @ApplicationContext private val ctx: Context, private val link: AgentLink, private val conn: Connection,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val done = ctx.getSharedPreferences("pcfiles", Context.MODE_PRIVATE)
    private val dir = File(ctx.cacheDir, "pcfetch")
    private val jobs = ConcurrentHashMap<String, Job>()
    private val line = Mutex()                          // 받기는 한 번에 하나 — 먼저 누른 것부터(Mutex 는 줄 선 차례대로 준다)

    private val _states = MutableStateFlow<Map<String, Fetch>>(done.all.mapNotNull { (id, uri) -> (uri as? String)?.let { id to Fetch.Done(it) } }.toMap())
    /** [FxFile.id] → 받기 상태. Done 은 받아 둔 것(앱을 다시 켜도 남는다) */
    val states: StateFlow<Map<String, Fetch>> = _states
    private val _notices = MutableSharedFlow<Pair<String, String?>>(extraBufferCapacity = 8)
    /** (알릴 말, 다 받은 파일의 id — 「열기」 단추를 달 것). 실패는 id 가 null */
    val notices: SharedFlow<Pair<String, String?>> = _notices

    private fun set(id: String, s: Fetch?) = _states.update { if (s == null) it - id else it + (id to s) }
    private fun part(id: String) = File(dir, hex(id) + ".part")

    suspend fun list(path: String): FxListing = listing(link.call("fx_ls", "dir" to path), path)

    suspend fun find(path: String, q: String): FxListing = listing(link.call("fx_find", "dir" to path, "q" to q), null)

    /** here = 그 목록의 폴더(fx_ls). null 이면 찾은 결과 — 줄마다 p 가 든 폴더 */
    private fun listing(o: JSONObject, here: String?): FxListing {
        fun rows(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }
        val dirs = rows(o.optJSONArray("dirs")).map { FxDir(here ?: it.optString("p"), it.optString("n"), it.optLong("m")) }
        val files = rows(o.optJSONArray("files")).map { FxFile(here ?: it.optString("p"), it.optString("n"), it.optLong("s"), it.optLong("m")) }
        return FxListing(dirs, files, o.optBoolean("cut"))
    }

    /** 받기. 이미 받는 중이거나 줄 서 있는 것은 건너뛴다 */
    fun get(files: List<FxFile>) {
        for (f in files) {
            val id = f.id
            if (jobs[id]?.isActive == true) continue
            set(id, Fetch.Running(part(id).length(), f.size))
            jobs[id] = scope.launch {
                try {
                    val uri = line.withLock { fetch(f) }
                    set(id, Fetch.Done(uri))
                    _notices.tryEmit("받았습니다: ${f.name}" to id)
                } catch (e: CancellationException) {    // 취소: 받던 것을 버린다
                    part(id).delete()
                    set(id, null)
                    throw e
                } catch (e: RequestError) {
                    set(id, Fetch.Failed(e.message ?: "받지 못했습니다."))
                    _notices.tryEmit("${f.name} 받기 실패: ${e.message}" to null)
                } catch (e: IOException) {
                    set(id, Fetch.Failed("폰에 저장하지 못했습니다."))
                    _notices.tryEmit("${f.name}: 폰에 저장하지 못했습니다" to null)
                } finally {
                    jobs.remove(id)
                }
            }
        }
    }

    fun cancel(id: String) { jobs[id]?.cancel() }
    fun cancelAll() { jobs.values.forEach { it.cancel() } }

    /** 받아 둔 파일의 주소. 「다운로드」에서 지워졌으면 기록을 지우고 null */
    private fun alive(id: String): Uri? {
        val uri = (_states.value[id] as? Fetch.Done)?.uri?.let(Uri::parse) ?: return null
        if (uriAlive(ctx, uri)) return uri
        done.edit().remove(id).apply()
        set(id, null)
        return null
    }

    /** 받아 둔 파일을 연다. 돌려주는 것은 사용자에게 보일 말(잘 열렸으면 null) */
    fun open(id: String): String? = start(id, false)
    /** 받아 둔 파일을 다른 앱으로 보낸다(안드로이드 공유 창) */
    fun share(id: String): String? = start(id, true)

    private fun start(id: String, send: Boolean): String? {
        val uri = alive(id) ?: return "파일이 지워졌습니다. 다시 받아 주세요."
        val type = ctx.contentResolver.getType(uri) ?: "application/octet-stream"
        val i = if (send) Intent.createChooser(Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
        else Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            null
        } catch (e: ActivityNotFoundException) {
            "이 파일을 열 앱이 없습니다. 「다운로드/Cooler」 폴더에 있습니다."
        }
    }

    private suspend fun fetch(f: FxFile): String {
        // ponytail: 「다운로드」에 권한 없이 넣는 길(MediaStore)이 안드로이드 10부터라 그 아래는 막는다
        if (Build.VERSION.SDK_INT < 29) throw RequestError("안드로이드 10 이상에서만 받을 수 있습니다.")
        val id = f.id
        val which = arrayOf<Pair<String, Any?>>("dir" to f.dir, "name" to f.name)
        val info = ask("fx_info", *which)
        val size = info.optLong("size", -1)
        val sha = info.optString("sha256").lowercase()
        if (size < 0 || sha.isEmpty()) throw RequestError("PC가 파일 정보를 주지 않았습니다.")
        if (size > FILE_MAX) throw RequestError("50MB가 넘는 파일은 받을 수 없습니다.")
        dir.mkdirs()
        val part = part(id)
        if (part.length() > size) part.delete()
        while (true) {
            val off = part.length()                     // 없으면 0 — 끊겼다 이어지면 받은 데서 잇는다
            set(id, Fetch.Running(off, size))
            if (off >= size) break
            val r = ask("fx_get", *which, "off" to off)
            val data = runCatching { Base64.decode(r.optString("data"), Base64.DEFAULT) }.getOrDefault(ByteArray(0))
            if (r.optLong("off", -1) != off || data.isEmpty() || off + data.size > size) throw RequestError("PC가 보낸 조각이 맞지 않습니다.")
            FileOutputStream(part, true).use { it.write(data) }
        }
        part.createNewFile()                            // 0바이트 파일
        if (sha256(part) != sha) {
            part.delete()
            throw RequestError("받은 파일이 원본과 다릅니다(받는 사이 PC에서 바뀌었을 수 있습니다). 다시 받아 주세요.")
        }
        val uri = saveToDownloads(ctx, part, safeFileName(info.optString("name").ifEmpty { f.name }))
        part.delete()
        done.edit().putString(id, uri).apply()
        return uri
    }

    /** 요청 하나. PC 가 거절한 것은 바로 실패, 끊김·무응답은 다시 이어질 때까지 1분 기다렸다가 같은 것을 다시 묻는다 */
    private suspend fun ask(t: String, vararg kv: Pair<String, Any?>): JSONObject {
        var tries = 0
        while (true) {
            try {
                return link.call(t, *kv)
            } catch (e: RequestError) {
                if (e.fromPc || link.locked.value) throw e
                val back = ++tries <= 5 && withTimeoutOrNull(60_000) { conn.state.first { it == ConnState.Ready } } != null
                if (!back) throw RequestError("연결이 끊겨 멈췄습니다. 다시 누르면 이어 받습니다.")
                delay(1000)
            }
        }
    }

    private fun hex(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
}
