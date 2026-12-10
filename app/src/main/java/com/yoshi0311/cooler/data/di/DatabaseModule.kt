package com.yoshi0311.cooler.data.di

import android.content.Context
import androidx.room.Room
import com.yoshi0311.cooler.data.AppDatabase
import com.yoshi0311.cooler.data.MessageDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
class DatabaseModule {
    @Provides fun messageDao(db: AppDatabase): MessageDao = db.messageDao()

    @Provides
    @Singleton
    fun db(@ApplicationContext ctx: Context): AppDatabase =
        Room.databaseBuilder(ctx, AppDatabase::class.java, "cooler.db")
            // 판이 바뀌어도 비우지 않는다 — 업데이트 뒤에도 읽음·별표·지움이 남아야 한다
            .addMigrations(*AppDatabase.MIGRATIONS).build()
}
