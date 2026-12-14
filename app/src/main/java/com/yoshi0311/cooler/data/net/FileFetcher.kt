package com.yoshi0311.cooler.data.net

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.MimeTypeMap
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** 첨부 하나의 받기 상태. 없으면 아직 안 받은 것 */
sealed interface Fetch {
    data class Running(val got: Long, val size: Long) : Fetch
    /** 「다운로드」에 넣어 둔 파일의 주소 */
    data class Done(val uri: String) : Fetch
    data class Failed(val why: String) : Fetch
}

const val FILE_MAX = 50L * 1024 * 1024

/** 파일 이름에 못 쓰는 글자를 바꾼다(PC 가 준 이름을 그대로 믿지 않는다) */
fun safeFileName(name: String): String =
    name.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[:*?\"<>|\\u0000-\\u001f]"), "_").trim().trim('.').take(120).ifEmpty { "첨부" }

/** ponytail: 한글 문서는 안드로이드가 모르는 확장자라 손으로 적는다. 뷰어가 못 열면 여기 값을 바꾼다 */
private val MIME = mapOf("hwp" to "application/x-hwp", "hwpx" to "application/hwp+zip")

internal fun sha256(f: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    f.inputStream().use { s ->
        val buf = ByteArray(65536)
        while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

/** 받은 파일을 「다운로드/Cooler」에 넣고 그 주소를 돌려준다(첨부 받기·PC 파일 받기가 같이 쓴다) */
@androidx.annotation.RequiresApi(29)
internal fun saveToDownloads(ctx: Context, src: File, name: String): String {
    val ext = name.substringAfterLast('.', "").lowercase()
    val mime = MIME[ext] ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    val r = ctx.contentResolver
    val uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Cooler")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }) ?: throw IOException("insert")
    try {
        (r.openOutputStream(uri) ?: throw IOException("open")).use { out -> src.inputStream().use { it.copyTo(out) } }
        r.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) {
        r.delete(uri, null, null)
        throw IOException(e)
    }
    return uri.toString()
}

/** 「다운로드」에 넣어 둔 파일이 아직 있나 */
internal fun uriAlive(ctx: Context, uri: Uri): Boolean =
    runCatching { ctx.contentResolver.query(uri, null, null, null, null)?.use { it.count > 0 } }.getOrNull() == true

/**
 * 첨부 파일 받기(docs/protocol.md 「첨부 파일 받기」). 폰이 한 조각씩 달라고 한다.
 * 받는 중인 것은 캐시의 .part 에 쌓는다 — 끊기거나 실패해도 남겨 두어, 다시 누르면 받은 데서 잇는다.
 * 다 받으면 SHA-256 을 맞춰 보고 「다운로드/Cooler」로 옮긴다.
 */
@Singleton
class FileFetcher @Inject constructor(@ApplicationContext private val ctx: Context, private val conn: Connection) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val done = ctx.getSharedPreferences("files", Context.MODE_PRIVATE)
    private val dir = File(ctx.cacheDir, "fetch")
    private val jobs = ConcurrentHashMap<String, Job>()

    private val _states = MutableStateFlow<Map<String, Fetch>>(done.all.mapNotNull { (id, uri) -> (uri as? String)?.let { id to Fetch.Done(it) } }.toMap())
    /** [id] → 상태 */
    val states: StateFlow<Map<String, Fetch>> = _states

    private fun set(id: String, s: Fetch?) = _states.update { if (s == null) it - id else it + (id to s) }
    private fun part(id: String) = File(dir, "$id.part")

    /** 지금 망이 요금이 나가는 망(이동통신)인가 */
    fun metered(): Boolean = ctx.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    fun start(box: String, key: Long, i: Int) {
        val id = id(box, key, i)
        if (jobs[id]?.isActive == true) return
        set(id, Fetch.Running(part(id).length(), 0))
        jobs[id] = scope.launch {
            try {
                set(id, Fetch.Done(fetch(id, box, key, i)))
            } catch (e: CancellationException) {       // 취소: 받던 것을 버린다
                part(id).delete()
                set(id, null)
                throw e
            } catch (e: RequestError) {
                set(id, Fetch.Failed(e.message ?: "받지 못했습니다."))
            } catch (e: IOException) {
                set(id, Fetch.Failed("폰에 저장하지 못했습니다."))
            }
        }
    }

    fun cancel(id: String) { jobs.remove(id)?.cancel() }

    /** 받아 둔 파일을 연다. 돌려주는 것은 사용자에게 보일 말(잘 열렸으면 null) */
    fun open(id: String): String? {
        val uri = (_states.value[id] as? Fetch.Done)?.uri?.let(Uri::parse) ?: return null
        val there = runCatching { ctx.contentResolver.query(uri, null, null, null, null)?.use { it.count > 0 } }.getOrNull() == true
        if (!there) {
            done.edit().remove(id).apply()
            set(id, null)
            return "파일이 지워졌습니다. 다시 받아 주세요."
        }
        return try {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, ctx.contentResolver.getType(uri))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            null
        } catch (e: ActivityNotFoundException) {
            "이 파일을 열 앱이 없습니다. 「다운로드/Cooler」 폴더에 있습니다."
        }
    }

    private suspend fun fetch(id: String, box: String, key: Long, i: Int): String {
        // ponytail: 「다운로드」에 권한 없이 넣는 길(MediaStore)이 안드로이드 10부터라 그 아래는 막는다
        if (Build.VERSION.SDK_INT < 29) throw RequestError("안드로이드 10 이상에서만 받을 수 있습니다.")
        val which = mapOf("box" to box, "key" to key, "i" to i)
        val info = ask("file_info", which)
        val size = info.optLong("size", -1)
        val sha = info.optString("sha256").lowercase()
        if (size < 0 || sha.isEmpty()) throw RequestError("PC가 파일 정보를 주지 않았습니다.")
        if (size > FILE_MAX) throw RequestError("50MB가 넘는 파일은 받을 수 없습니다.")
        dir.mkdirs()
        val part = part(id)
        if (part.length() > size) part.delete()
        while (true) {
            val off = part.length()                 // 없으면 0 — 끊겼다 이어지면 받은 데서 잇는다
            set(id, Fetch.Running(off, size))
            if (off >= size) break
            val f = ask("file_get", which + ("off" to off))
            val data = runCatching { Base64.decode(f.optString("data"), Base64.DEFAULT) }.getOrDefault(ByteArray(0))
            if (f.optLong("off", -1) != off || data.isEmpty() || off + data.size > size) throw RequestError("PC가 보낸 조각이 맞지 않습니다.")
            FileOutputStream(part, true).use { it.write(data) }
        }
        part.createNewFile()                        // 0바이트 파일
        if (sha256(part) != sha) {
            part.delete()
            throw RequestError("받은 파일이 원본과 다릅니다. 다시 받아 주세요.")
        }
        val uri = toDownloads(part, safeFileName(info.optString("name")))
        part.delete()
        done.edit().putString(id, uri).apply()
        return uri
    }

    /** 요청 하나. PC 가 거절한 것은 바로 실패, 끊김·무응답은 다시 이어질 때까지 1분 기다렸다가 같은 것을 다시 묻는다 */
    private suspend fun ask(t: String, fields: Map<String, Any?>): JSONObject {
        var tries = 0
        while (true) {
            try {
                return conn.request(t, fields).first()
            } catch (e: RequestError) {
                if (e.fromPc) throw e
                val back = ++tries <= 5 && withTimeoutOrNull(60_000) { conn.state.first { it == ConnState.Ready } } != null
                if (!back) throw RequestError("연결이 끊겨 멈췄습니다. 다시 누르면 이어 받습니다.")
                delay(1000)
            }
        }
    }

    @androidx.annotation.RequiresApi(29)
    private fun toDownloads(src: File, name: String): String = saveToDownloads(ctx, src, name)

    companion object {
        fun id(box: String, key: Long, i: Int) = "${box}_${key}_$i"
    }
}
