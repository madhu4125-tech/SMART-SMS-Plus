package com.smartsmsplus.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ThreadEntity::class,
        MessageEntity::class,
        MessageFtsEntity::class,
        SenderRuleEntity::class,
        BlockedKeywordEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class SmartSmsDatabase : RoomDatabase() {
    abstract fun threadDao(): ThreadDao
    abstract fun messageDao(): MessageDao
    abstract fun ruleDao(): RuleDao

    companion object {
        const val DB_NAME = "smart_sms.db"

        fun create(context: Context): SmartSmsDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                SmartSmsDatabase::class.java,
                DB_NAME
            ).build()
    }
}
