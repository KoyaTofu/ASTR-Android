package io.github.koyatofu.astr.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import io.github.koyatofu.astr.data.conversation.ConversationDao
import io.github.koyatofu.astr.data.conversation.ConversationEntity
import io.github.koyatofu.astr.data.conversation.MessageEntity
import io.github.koyatofu.astr.data.usage.UsageDao
import io.github.koyatofu.astr.data.usage.UsageEntity
import java.time.LocalDate
import kotlin.time.Instant

/** ASTR の表をまとめたデータベース。表の形は app/schemas/ に書き出す。 */
@Database(
    entities = [ConversationEntity::class, MessageEntity::class, UsageEntity::class],
    version = 1,
    exportSchema = true
)
@TypeConverters(AstrConverters::class)
internal abstract class AstrDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao

    abstract fun usageDao(): UsageDao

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
