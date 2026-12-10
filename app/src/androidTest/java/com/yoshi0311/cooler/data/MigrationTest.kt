package com.yoshi0311.cooler.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 옛 판(1·2)의 DB 가 지금 판으로 넘어올 때 메시지와 읽음·별표가 그대로 남는지 본다 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val name = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test
    fun from1KeepsMessages() {
        helper.createDatabase(name, 1).apply {
            execSQL("INSERT INTO messages VALUES ('recv', 7, '보낸이', '제목', '본문', 0, '2026-12-01', '2026-12-01', '', '', '', '[]', 0, 1)")
            close()
        }
        helper.runMigrationsAndValidate(name, 3, true, *AppDatabase.MIGRATIONS).apply {
            query("SELECT title, unread, starred, deleted FROM messages WHERE `key` = 7").use {
                it.moveToFirst()
                assertEquals("제목", it.getString(0))
                assertEquals(0, it.getInt(1))
                assertEquals(1, it.getInt(2))
                assertEquals(0, it.getInt(3))
            }
            close()
        }
    }

    @Test
    fun from2KeepsDeleted() {
        helper.createDatabase(name, 2).apply {
            execSQL("INSERT INTO messages VALUES ('recv', 8, '보낸이', '제목', '본문', 0, '2026-12-01', '2026-12-01', '', '', '', '[]', 1, 0, 1)")
            close()
        }
        helper.runMigrationsAndValidate(name, 3, true, *AppDatabase.MIGRATIONS).apply {
            query("SELECT deleted FROM messages WHERE `key` = 8").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
            close()
        }
    }

    /** 이전 규칙만으로 지금 앱이 열리는지(Room 이 모양을 맞춰 본다) */
    @Test
    fun openAfterAll() {
        helper.createDatabase(name, 1).close()
        Room.databaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java, name)
            .addMigrations(*AppDatabase.MIGRATIONS).build().apply { openHelper.writableDatabase; close() }
    }
}
