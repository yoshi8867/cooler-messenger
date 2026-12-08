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
            // ponytail: 판이 바뀌면 비우고 PC 에서 다시 받는다(읽음·별표는 사라진다). 배포 뒤에는 Migration 을 쓴다
            .fallbackToDestructiveMigration(dropAllTables = true).build()
}
