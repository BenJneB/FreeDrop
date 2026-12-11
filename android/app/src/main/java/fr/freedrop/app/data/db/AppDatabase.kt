package fr.freedrop.app.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.Store
import java.time.Instant

/**
 * Version 2 (J6) : colonne `reminded`. Version 3 (V1) : colonne `source`. Version 4 (V4) : table `check_log`.
 * Version 5 (V5) : prix habituel et description des jeux. Version 6 (V6) : type de contenu et DRM-Free des jeux,
 * colonne `allFailed` du journal. Version 7 (V7) : jeux Android (Google Play) supprimés, schéma inchangé.
 * Version 8 (W1) : colonnes `owned` et `ownedRejected` des jeux, table `steam_library`. Version 9 (W2) : colonnes
 * `rating` et `ratingChecked` des jeux. Version 10 (W4) : colonne `claimUrl` des jeux.
 * Version 11 (W5) : colonne `claimedAt` des jeux.
 * Migrations automatiques, à partir des schémas versionnés dans app/schemas.
 */
@Database(
    entities = [GameEntity::class, CheckLogEntry::class, LibraryGame::class],
    version = 11,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3, spec = AppDatabase.AddSource::class),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6, spec = AppDatabase.AddAllFailed::class),
        AutoMigration(from = 6, to = 7, spec = AppDatabase.RemoveGooglePlay::class),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9),
        AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11),
    ],
)
@TypeConverters(InstantConverter::class, StoreConverter::class, SourceErrorsConverter::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun gameDao(): GameDao
    abstract fun checkLogDao(): CheckLogDao
    abstract fun libraryDao(): LibraryDao

    /** Remplit la nouvelle colonne `source` des jeux existants d'après le préfixe de leur id (`epic:`, `gp:`). */
    class AddSource : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            for (source in Source.entries) {
                db.execSQL("UPDATE games SET source = ? WHERE id LIKE ?", arrayOf(source.name, "${source.idPrefix}%"))
            }
        }
    }

    /**
     * Remplit `allFailed` des vérifications déjà journalisées : jusqu'en V5, les sources étaient Epic et GamerPower,
     * toutes deux interrogées à chaque fois.
     */
    class AddAllFailed : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("UPDATE check_log SET allFailed = 1 WHERE errors LIKE '%EPIC=%' AND errors LIKE '%GAMERPOWER=%'")
        }
    }

    /**
     * Google Play et le type « Jeux Android » sont retirés de l'appli (V7) : leurs jeux sont supprimés, sinon la
     * lecture de leur boutique ou de leur type, inconnus, échouerait. Même un jeu récupéré : ce n'était pas un jeu PC.
     */
    class RemoveGooglePlay : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("DELETE FROM games WHERE store = 'Google Play' OR kind = 'ANDROID'")
        }
    }

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, DATABASE_NAME).build()

        const val DATABASE_NAME = "freedrop.db"
    }
}

/** Les dates sont stockées en millisecondes depuis 1970 (UTC). */
class InstantConverter {
    @TypeConverter
    fun toMillis(instant: Instant?): Long? = instant?.toEpochMilli()

    @TypeConverter
    fun fromMillis(millis: Long?): Instant? = millis?.let(Instant::ofEpochMilli)
}

/** La boutique est stockée sous son libellé, comme avant l'enum (aucune donnée à migrer). */
class StoreConverter {
    @TypeConverter
    fun toLabel(store: Store): String = store.label

    @TypeConverter
    fun fromLabel(label: String): Store =
        requireNotNull(Store.fromLabel(label)) { "Boutique inconnue en base : $label" }
}
