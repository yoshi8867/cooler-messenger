package com.yoshi0311.cooler.data

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(entities = [MessageEntity::class, VecEntity::class], version = 3)
abstract class AppDatabase : RoomDatabase() {
    abstract fun messageDao(): MessageDao
}
