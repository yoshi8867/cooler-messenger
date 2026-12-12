package com.yoshi0311.cooler.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.widget.Toast
import com.yoshi0311.cooler.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** GitHub Releases 의 최신 판 */
data class Release(val code: Int, val name: String, val apk: String, val sha256: String, val notes: String, val size: Long = 0) {
    /** 받을 크기를 「12.3MB」 꼴로. 모르면 null */
    val sizeText: String? get() = when {
        size <= 0 -> null
        size < 1024 * 1024 -> "%.0fKB".format(size / 1024.0)
        else -> "%.1fMB".format(size / (1024.0 * 1024))
    }
}

/**
 * 앱 안 업데이트. 설정의 「앱 업데이트」를 눌렀을 때만 움직인다(저절로 찾지 않는다).
 * 받은 APK 는 네 가지를 다 맞아야 설치 화면을 띄운다 — GitHub 가 털려도 로컬 서명 키 없이는 설치되지 않게:
 *  1. update.json 의 sha256 과 같다  2. 패키지 이름이 이 앱과 같고 판 번호가 더 크다
 *  3. 지금 깔린 서명이 받은 APK 의 서명 계보 안에 있다
 *  4. 받은 APK 의 지금 서명이 박아 둔 릴리스 인증서 지문(RELEASE_CERT)과 같다 — 공개된 debug 키로
 *     제 계보를 만들어 붙인 APK 를 막는다(지금 폰의 앱이 아직 debug 서명일 때 3만으로는 못 막는다)
 * 업데이트는 PackageInstaller 로 덮어 깐다(지우고 깔지 않으므로 Keystore 열쇠·DB·설정이 남는다).
 */
@Singleton
class Updater @Inject constructor(@ApplicationContext private val ctx: Context, private val backup: Backup) {
    private val http by lazy { OkHttpClient() }
    private val dir get() = File(ctx.cacheDir, "update")

    /** 최신 판을 묻는다. 지금보다 새것이 없으면 null */
    fun check(): Release? {
        val j = JSONObject(get("$BASE/latest/download/update.json").use { it.body!!.string() })
        val r = Release(j.getInt("versionCode"), j.getString("versionName"), j.getString("apk"), j.getString("sha256").lowercase(), j.optString("notes"))
        require(APK_NAME.matches(r.apk) && SHA.matches(r.sha256)) { "update.json 모양이 이상합니다" }
        if (r.code <= BuildConfig.VERSION_CODE) return null
        // 받을 크기: update.json 에 적혀 있으면 그것, 없으면(옛 릴리스) APK 의 머리만 물어본다. 못 알아내도 업데이트는 된다
        val size = j.optLong("size", 0).takeIf { it > 0 } ?: runCatching {
            http.newCall(Request.Builder().url("$BASE/download/v${r.code}/${r.apk}").head().build()).execute()
                .use { if (it.isSuccessful) it.header("Content-Length")?.toLongOrNull() else null }
        }.getOrNull() ?: 0
        return r.copy(size = size)
    }

    /** 받아서 확인하고 설치 화면을 띄운다. 막히면 까닭(한국어)을, 설치로 넘어가면 null */
    fun install(r: Release): String? {
        if (android.os.Build.VERSION.SDK_INT < 28) return "앱 안 업데이트는 안드로이드 9 이상에서만 됩니다"
        if (RELEASE_CERT.isBlank()) return "이 앱에 릴리스 인증서 지문이 없어 업데이트를 확인할 수 없습니다"
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:" + ctx.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return "「이 출처 허용」을 켠 뒤 다시 눌러 주세요"
        }
        dir.deleteRecursively(); dir.mkdirs()
        val apk = File(dir, r.apk)
        get("$BASE/download/v${r.code}/${r.apk}").use { res ->
            val len = res.body!!.contentLength()
            if (len > MAX_BYTES) return "APK 가 너무 큽니다"
            res.body!!.byteStream().use { input -> apk.outputStream().use { input.copyTo(it) } }
        }
        verify(apk, r)?.let { apk.delete(); return it }

        // 혹시 업데이트가 DB 를 망가뜨려도 되돌릴 수 있게 앱 안에 사본을 남긴다
        runCatching { backup.exportBeforeUpdate() }.onFailure { apk.delete(); return "설치 전 자료 사본을 만들지 못했습니다: ${it.message}" }

        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(ctx.packageName) }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            apk.inputStream().use { input -> s.openWrite("cooler.apk", 0, apk.length()).use { input.copyTo(it); s.fsync(it) } }
            val done = PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallResult::class.java).setPackage(ctx.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            s.commit(done.intentSender)
        }
        apk.delete()
        return null
    }

    /** 위 1~4. 맞으면 null */
    @androidx.annotation.RequiresApi(28)
    internal fun verify(apk: File, r: Release): String? {
        if (sha256(apk.readBytes()) != r.sha256) return "받은 파일이 update.json 과 다릅니다(내려받기 오류이거나 바꿔치기)"
        val pm = ctx.packageManager
        val got = pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: return "APK 를 읽을 수 없습니다"
        if (got.packageName != ctx.packageName) return "다른 앱의 APK 입니다"
        if (got.longVersionCode != r.code.toLong() || got.longVersionCode <= BuildConfig.VERSION_CODE) return "판 번호가 맞지 않습니다"
        val gotInfo = got.signingInfo ?: return "APK 서명이 없습니다"
        if (gotInfo.hasMultipleSigners()) return "서명이 여럿인 APK 는 받지 않습니다"
        val history = gotInfo.signingCertificateHistory.map { certHash(it) }   // 맨 앞이 처음 키, 맨 뒤가 지금 키
        val mine = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo!!
        val mineNow = certHash(mine.signingCertificateHistory.last())
        if (mineNow !in history) return "경고: 지금 앱과 서명이 이어지지 않는 APK 입니다. 설치하지 않았습니다"
        if (history.last() != RELEASE_CERT.lowercase()) return "경고: 릴리스 키로 서명되지 않은 APK 입니다. 설치하지 않았습니다"
        return null
    }

    private fun get(url: String) = http.newCall(Request.Builder().url(url).build()).execute().also {
        if (!it.isSuccessful) { it.close(); error("내려받기 실패 (${it.code})") }
    }

    /** 설치 결과를 받는다. 사용자 확인이 필요하면 설치 화면을 띄운다 */
    class InstallResult : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (val st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION ->
                    @Suppress("DEPRECATION") (i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                PackageInstaller.STATUS_SUCCESS -> Toast.makeText(c, "업데이트했습니다", Toast.LENGTH_LONG).show()
                PackageInstaller.STATUS_FAILURE_ABORTED -> Toast.makeText(c, "업데이트를 취소했습니다", Toast.LENGTH_LONG).show()
                else -> Toast.makeText(c, "업데이트하지 못했습니다(${statusText(st)})", Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        private const val BASE = "https://github.com/yoshi8867/cooler-messenger/releases"
        /** 릴리스 인증서(새 키)의 SHA-256 지문. 공개해도 되는 값 — gradle.properties 의 coolerReleaseCert */
        private val RELEASE_CERT = BuildConfig.RELEASE_CERT
        private val APK_NAME = Regex("cooler-\\d{1,6}\\.apk")
        private val SHA = Regex("[0-9a-f]{64}")
        private const val MAX_BYTES = 300L * 1024 * 1024

        fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
        private fun certHash(s: Signature) = sha256(s.toByteArray())

        private fun statusText(st: Int) = when (st) {
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "깔린 앱과 충돌 — 서명이 다를 수 있습니다"
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "이 폰과 맞지 않습니다"
            PackageInstaller.STATUS_FAILURE_INVALID -> "APK 가 올바르지 않습니다"
            PackageInstaller.STATUS_FAILURE_STORAGE -> "저장 공간이 모자랍니다"
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "폰이 설치를 막았습니다"
            else -> "오류 $st"
        }
    }
}
