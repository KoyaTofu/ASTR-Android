package io.github.koyatofu.astr.data.db

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import io.github.koyatofu.astr.data.conversation.ChatSessionEntity
import io.github.koyatofu.astr.data.conversation.ConversationDao
import io.github.koyatofu.astr.data.conversation.MessageEntity
import io.github.koyatofu.astr.data.memory.MemoryDao
import io.github.koyatofu.astr.data.memory.MemoryEntity
import io.github.koyatofu.astr.data.quiet.QuietStatusDao
import io.github.koyatofu.astr.data.quiet.QuietStatusEntity
import io.github.koyatofu.astr.data.timer.TimerDao
import io.github.koyatofu.astr.data.timer.TimerEntity
import io.github.koyatofu.astr.data.timetable.TimetableDao
import io.github.koyatofu.astr.data.timetable.TimetableEntryEntity
import io.github.koyatofu.astr.data.timetable.TimetableExceptionEntity
import io.github.koyatofu.astr.data.usage.UsageDao
import io.github.koyatofu.astr.data.usage.UsageEntity
import java.time.LocalDate
import kotlin.time.Instant

/** ASTR の表をまとめたデータベース。表の形は app/schemas/ に書き出す。 */
@Database(
    entities = [
        ChatSessionEntity::class,
        MessageEntity::class,
        UsageEntity::class,
        QuietStatusEntity::class,
        TimetableEntryEntity::class,
        TimetableExceptionEntity::class,
        TimerEntity::class,
        MemoryEntity::class
    ],
    version = 6,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6)
    ]
)
@TypeConverters(AstrConverters::class)
internal abstract class AstrDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao

    abstract fun usageDao(): UsageDao

    abstract fun quietStatusDao(): QuietStatusDao

    abstract fun timetableDao(): TimetableDao

    abstract fun timerDao(): TimerDao

    abstract fun memoryDao(): MemoryDao

    companion object {
        const val NAME = "astr.db"
    }
}

/** 時刻はミリ秒、日付は ISO の文字列（2026-12-20）で保存する。 */
internal class AstrConverters {
    @TypeConverter
    fun instantToMillis(value: Instant): Long = value.toEpochMilliseconds()

    @TypeConverter
    fun millisToInstant(value: Long): Instant = Instant.fromEpochMilliseconds(value)

    @TypeConverter
    fun dateToText(value: LocalDate): String = value.toString()

    @TypeConverter
    fun textToDate(value: String): LocalDate = LocalDate.parse(value)
}
