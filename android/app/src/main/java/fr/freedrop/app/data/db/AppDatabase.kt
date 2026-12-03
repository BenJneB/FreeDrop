package fr.freedrop.app.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import java.time.Instant

/** Version 2 (J6) : colonne `reminded`, ajoutée par migration automatique (schémas dans app/schemas). */
@Database(entities = [GameEntity::class], version = 2, autoMigrations = [AutoMigration(from = 1, to = 2)])
@TypeConverters(InstantConverter::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun gameDao(): GameDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "freedrop.db").build()
    }
}

/** Les dates sont stockées en millisecondes depuis 1970 (UTC). */
class InstantConverter {
    @TypeConverter
    fun toMillis(instant: Instant?): Long? = instant?.toEpochMilli()

    @TypeConverter
    fun fromMillis(millis: Long?): Instant? = millis?.let(Instant::ofEpochMilli)
}
