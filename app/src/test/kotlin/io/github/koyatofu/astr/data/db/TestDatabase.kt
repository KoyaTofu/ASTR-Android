package io.github.koyatofu.astr.data.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider

/** テスト用の、メモリの上だけのデータベース。 */
internal fun inMemoryDatabase(): AstrDatabase = Room.inMemoryDatabaseBuilder(
    ApplicationProvider.getApplicationContext(),
    AstrDatabase::class.java
).build()
