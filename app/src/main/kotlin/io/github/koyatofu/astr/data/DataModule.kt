package io.github.koyatofu.astr.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.github.koyatofu.astr.data.conversation.ConversationDao
import io.github.koyatofu.astr.data.conversation.ConversationRepository
import io.github.koyatofu.astr.data.conversation.OfflineFirstConversationRepository
import io.github.koyatofu.astr.data.crypto.TextCipher
import io.github.koyatofu.astr.data.crypto.TextKeyStore
import io.github.koyatofu.astr.data.crypto.WrappedKeyTextCipher
import io.github.koyatofu.astr.data.db.AstrDatabase
import io.github.koyatofu.astr.data.memory.MemoryDao
import io.github.koyatofu.astr.data.memory.MemoryRepository
import io.github.koyatofu.astr.data.memory.RoomMemoryRepository
import io.github.koyatofu.astr.data.quiet.QuietStatusDao
import io.github.koyatofu.astr.data.quiet.QuietStatusRepository
import io.github.koyatofu.astr.data.quiet.RoomQuietStatusRepository
import io.github.koyatofu.astr.data.settings.DataStoreSettingsRepository
import io.github.koyatofu.astr.data.settings.KeystoreSecretCipher
import io.github.koyatofu.astr.data.settings.SecretCipher
import io.github.koyatofu.astr.data.settings.SettingsRepository
import io.github.koyatofu.astr.data.timer.RoomTimerRepository
import io.github.koyatofu.astr.data.timer.TimerDao
import io.github.koyatofu.astr.data.timer.TimerRepository
import io.github.koyatofu.astr.data.timetable.RoomTimetableRepository
import io.github.koyatofu.astr.data.timetable.TimetableDao
import io.github.koyatofu.astr.data.timetable.TimetableRepository
import io.github.koyatofu.astr.data.usage.RoomUsageRepository
import io.github.koyatofu.astr.data.usage.UsageDao
import io.github.koyatofu.astr.data.usage.UsageRepository
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal abstract class DataModule {
    @Binds
    abstract fun conversationRepository(
        repository: OfflineFirstConversationRepository
    ): ConversationRepository

    @Binds
    abstract fun usageRepository(repository: RoomUsageRepository): UsageRepository

    @Binds
    abstract fun quietStatusRepository(repository: RoomQuietStatusRepository): QuietStatusRepository

    @Binds
    abstract fun timetableRepository(repository: RoomTimetableRepository): TimetableRepository

    @Binds
    abstract fun timerRepository(repository: RoomTimerRepository): TimerRepository

    @Binds
    abstract fun memoryRepository(repository: RoomMemoryRepository): MemoryRepository

    @Binds
    abstract fun textCipher(cipher: WrappedKeyTextCipher): TextCipher

    @Binds
    @Singleton
    abstract fun settingsRepository(repository: DataStoreSettingsRepository): SettingsRepository

    @Binds
    abstract fun secretCipher(cipher: KeystoreSecretCipher): SecretCipher

    companion object {
        @Provides
        @Singleton
        fun database(@ApplicationContext context: Context): AstrDatabase =
            Room.databaseBuilder(context, AstrDatabase::class.java, AstrDatabase.NAME).build()

        @Provides
        fun conversationDao(database: AstrDatabase): ConversationDao = database.conversationDao()

        @Provides
        fun usageDao(database: AstrDatabase): UsageDao = database.usageDao()

        @Provides
        fun quietStatusDao(database: AstrDatabase): QuietStatusDao = database.quietStatusDao()

        @Provides
        fun timetableDao(database: AstrDatabase): TimetableDao = database.timetableDao()

        @Provides
        fun timerDao(database: AstrDatabase): TimerDao = database.timerDao()

        @Provides
        fun memoryDao(database: AstrDatabase): MemoryDao = database.memoryDao()

        // DataStore は 1 つのファイルに 1 つだけ作る決まりがあるので、アプリ全体で 1 つにする
        @Provides
        @Singleton
        fun settingsStore(@ApplicationContext context: Context): DataStore<Preferences> =
            PreferenceDataStoreFactory.create(
                // 壊れたファイルは初期値で置き換える。API キーは入れ直してもらう
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
            ) { context.preferencesDataStoreFile("settings") }

        @Provides
        @Singleton
        @TextKeyStore
        fun textKeyStore(@ApplicationContext context: Context): DataStore<Preferences> =
            PreferenceDataStoreFactory.create(
                // 壊れたら新しい鍵から始める。前の文章は消さず、「読めなくなった」と出す（D-50）
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
            ) { context.preferencesDataStoreFile("text_keys") }
    }
}
