package com.yoshi0311.cooler.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 자료 내보내기·들여오기(zip). 쪽지 DB·설정·연락처·조직도·시간표만 싣는다.
 * 열쇠(SecretStore 의 secrets.xml, Keystore)는 싣지 않는다 — 새 폰에서는 PC 와 다시 짝짓는다.
 * zip 은 암호화하지 않으므로 쪽지 본문이 그대로 들어 있다. 받은 사람만 둘 곳에 둔다.
 */
@Singleton
class Backup @Inject constructor(@ApplicationContext private val ctx: Context, private val db: AppDatabase) {
    private val dbFile get() = ctx.getDatabasePath(DB)

    /** zip 안 이름 → 폰 안 파일. 이 목록 밖의 이름은 들여올 때 버린다(경로 넘나들기 막기) */
    private fun files(): Map<String, File> {
        val data = ctx.filesDir.parentFile!!
        return mapOf(
            DB to dbFile,
            "settings.xml" to File(data, "shared_prefs/settings.xml"),
            "contacts.json" to File(ctx.filesDir, "contacts.json"),
            "org.json" to File(ctx.filesDir, "org.json"),
            "timetable.json" to File(ctx.filesDir, "timetable.json"),
        )
    }

    fun export(out: OutputStream) {
        // WAL 에 남은 것을 본 파일로 모은 뒤 본 파일만 싣는다
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() }
        ZipOutputStream(out).use { z ->
            for ((name, f) in files()) if (f.isFile) {
                z.putNextEntry(ZipEntry(name)); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
            }
        }
    }

    /** 업데이트 설치 직전에 폰 안(앱 전용 칸)에 남겨 두는 사본. 업데이트가 DB 를 망가뜨려도 되돌릴 수 있게 */
    fun exportBeforeUpdate(): File = File(ctx.filesDir, "before-update.zip").also { f -> f.outputStream().use { export(it) } }

    /**
     * zip 을 펼쳐 지금 자료를 갈아 끼운다. 성공하면 앱을 다시 켜야 한다(열린 DB·prefs 를 버리려고).
     * 지금 앱보다 새 판의 DB 는 받지 않는다(열 수 없어 앱이 멈춘다).
     */
    fun import(input: InputStream): String? {
        val tmp = File(ctx.cacheDir, "import").apply { deleteRecursively(); mkdirs() }
        try {
            val allowed = files()
            ZipInputStream(input).use { z ->
                generateSequence { z.nextEntry }.forEach { e ->
                    if (!e.isDirectory && e.name in allowed) File(tmp, e.name).outputStream().use { z.copyTo(it) }
                }
            }
            val newDb = File(tmp, DB)
            if (!newDb.isFile) return "꿀메신저가 내보낸 zip이 아닙니다(쪽지 DB가 없음)"
            val ver = runCatching {
                SQLiteDatabase.openDatabase(newDb.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version }
            }.getOrNull() ?: return "쪽지 DB를 열 수 없습니다"
            if (ver > DB_VERSION) return "더 새 판의 앱에서 내보낸 자료입니다. 앱을 먼저 업데이트해 주세요"

            db.close()
            listOf("-wal", "-shm", "-journal").forEach { File(dbFile.path + it).delete() }
            for ((name, f) in allowed) File(tmp, name).takeIf { it.isFile }?.let { src ->
                f.parentFile?.mkdirs(); src.copyTo(f, overwrite = true)
            }
            return null
        } finally {
            tmp.deleteRecursively()
        }
    }

    companion object {
        const val DB = "cooler.db"
        const val DB_VERSION = 3   // AppDatabase 의 version 과 같아야 한다
    }
}
