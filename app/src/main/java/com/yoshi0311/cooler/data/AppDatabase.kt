package com.yoshi0311.cooler.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [MessageEntity::class], version = 4)
abstract class AppDatabase : RoomDatabase() {
    abstract fun messageDao(): MessageDao

    companion object {
        /** 1→2: 지운 메시지 표시(deleted) 칸을 덧붙인다 */
        val M1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) =
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `deleted` INTEGER NOT NULL DEFAULT 0")
        }

        /** 2→3: 뜻으로 찾기의 벡터 표(vecs)를 만든다 */
        val M2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) =
                db.execSQL("CREATE TABLE IF NOT EXISTS `vecs` (`box` TEXT NOT NULL, `key` INTEGER NOT NULL, `tag` INTEGER NOT NULL, `v` BLOB NOT NULL, PRIMARY KEY(`box`, `key`))")
        }

        /** 3→4: 뜻으로 찾기를 PC(꿀메신저PC)가 하게 되어 폰의 벡터 표(vecs)를 버린다 */
        val M3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) = db.execSQL("DROP TABLE IF EXISTS `vecs`")
        }

        /** 판을 올릴 때마다 여기에 하나씩 더한다. 빠지면 앱이 열리지 않는다(지우고 새로 만들지 않는다) */
        val MIGRATIONS = arrayOf(M1_2, M2_3, M3_4)
    }
}
