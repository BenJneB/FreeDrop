package fr.freedrop.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import java.time.Instant

/**
 * Un jeu gardé en base : la fiche renvoyée par la source, plus l'état local.
 * Un jeu « à venir » (Epic) a un [startsAt] dans le futur ; il garde le même id quand il devient « en cours ».
 */
@Entity(tableName = "games")
data class GameEntity(
    @PrimaryKey val id: String,
    val title: String,
    val store: String,
    val url: String,
    val imageUrl: String?,
    val startsAt: Instant?,
    val endsAt: Instant?,
    val firstSeenAt: Instant,
    /** Dernière vérification où la source proposait encore ce jeu. */
    val lastSeenAt: Instant,
    /** La source le proposait à sa dernière vérification réussie (sert pour les offres GamerPower sans date de fin). */
    val available: Boolean,
    val notified: Boolean = false,
    val claimed: Boolean = false,
    val dismissed: Boolean = false,
    /** Rappel « se termine bientôt » déjà envoyé (ajouté en version 2 de la base). */
    @ColumnInfo(defaultValue = "0") val reminded: Boolean = false,
)

/** L'offre n'a pas encore commencé (jeu Epic « à venir »). */
fun GameEntity.isUpcoming(now: Instant): Boolean = startsAt != null && startsAt > now

/** L'offre est terminée, même si la source ne l'a pas encore retirée. */
fun GameEntity.isExpired(now: Instant): Boolean = endsAt != null && endsAt <= now
