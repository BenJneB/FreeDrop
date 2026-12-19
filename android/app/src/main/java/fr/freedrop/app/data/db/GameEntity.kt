package fr.freedrop.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import fr.freedrop.app.data.source.Kind
import fr.freedrop.app.data.source.Source
import fr.freedrop.app.data.source.Store
import fr.freedrop.app.data.source.isExpired
import fr.freedrop.app.data.source.isUpcoming
import java.time.Instant

/**
 * Un jeu gardé en base : la fiche renvoyée par la source, plus l'état local.
 * Un jeu « à venir » (Epic) a un [startsAt] dans le futur ; il garde le même id quand il devient « en cours ».
 */
@Entity(tableName = "games")
data class GameEntity(
    @PrimaryKey val id: String,
    /** Source qui a renvoyé le jeu (ajoutée en version 3 de la base, remplie d'après le préfixe de l'id). */
    @ColumnInfo(defaultValue = "") val source: Source,
    val title: String,
    val store: Store,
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
    /** Prix habituel tel que la source l'affiche (« 19,99 € », « $19.99 ») ; colonnes ajoutées en version 5. */
    val worth: String? = null,
    /** Prix habituel en centimes de [currency], quand il est lisible (sert au total économisé). */
    val worthCents: Long? = null,
    /** Code ISO de la devise de [worthCents] (« EUR », « USD »). */
    val currency: String? = null,
    /** Courte présentation du jeu, null si la source n'en donne pas d'utile. */
    val description: String? = null,
    /** Type de contenu (jeu PC, DLC) ; colonnes `kind` et `drmFree` ajoutées en version 6. */
    @ColumnInfo(defaultValue = "GAME") val kind: Kind = Kind.GAME,
    /** Offre sans DRM (badge « DRM-Free »). */
    @ColumnInfo(defaultValue = "0") val drmFree: Boolean = false,
    /**
     * Déjà dans la bibliothèque Steam de l'utilisateur (W1, version 8 de la base) : ni affiché à l'accueil ni notifié.
     * Recalculé à chaque vérification et à chaque lecture de la bibliothèque.
     */
    @ColumnInfo(defaultValue = "0") val owned: Boolean = false,
    /** L'utilisateur a corrigé une fausse correspondance (« Ce n'est pas le cas ») : jamais plus [owned]. */
    @ColumnInfo(defaultValue = "0") val ownedRejected: Boolean = false,
    /** Note des joueurs Steam, en % d'avis positifs (W2, version 9 de la base) ; null : inconnue. */
    val rating: Int? = null,
    /** La note a été cherchée (trouvée ou non) : elle n'est lue qu'une fois par jeu. */
    @ColumnInfo(defaultValue = "0") val ratingChecked: Boolean = false,
    /** Page qui ajoute directement le jeu (commande Epic, W4, version 10 de la base) ; null : [url]. */
    val claimUrl: String? = null,
    /**
     * Moment où l'utilisateur l'a marqué récupéré (W5, version 11 de la base) ; null si pas récupéré, ou récupéré
     * avant la version 11 (les statistiques prennent alors [firstSeenAt]).
     */
    val claimedAt: Instant? = null,
)

/** L'offre n'a pas encore commencé (jeu Epic « à venir »). */
fun GameEntity.isUpcoming(now: Instant): Boolean = isUpcoming(startsAt, now)

/** L'offre est terminée, même si la source ne l'a pas encore retirée. */
fun GameEntity.isExpired(now: Instant): Boolean = isExpired(endsAt, now)

/** L'offre est finie : retirée par sa source ou date de fin passée (historique, section « Terminés »). */
fun GameEntity.isEnded(now: Instant): Boolean = !available || isExpired(now)

/** Boutiques de ces jeux, dans l'ordre de [Store] : chaque bouton de filtre garde sa place d'un jour à l'autre. */
fun Iterable<GameEntity>.storesPresent(): List<Store> = map { it.store }.distinct().sorted()

/** Page ouverte par « Récupérer » (accueil, notification, widget) : la commande directe si connue, sinon la fiche. */
val GameEntity.claimTarget: String get() = claimUrl ?: url
