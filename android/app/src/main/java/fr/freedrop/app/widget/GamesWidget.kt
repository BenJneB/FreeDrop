package fr.freedrop.app.widget

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import fr.freedrop.app.MainActivity
import fr.freedrop.app.R
import fr.freedrop.app.appContainer
import fr.freedrop.app.data.db.GameEntity
import fr.freedrop.app.data.db.claimTarget
import fr.freedrop.app.ui.remainingText
import fr.freedrop.app.ui.splitGames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID

/**
 * Widget d'écran d'accueil (V7) : jeux en cours, comme l'accueil de l'appli (boutiques et types suivis, ni récupérés
 * ni ignorés, donc pas encore ajoutés). Toucher un jeu ouvre sa page pour l'ajouter et le marque récupéré
 * ([WidgetClaimActivity]) ; toucher l'en-tête ouvre l'appli.
 *
 * Mises à jour : à chaque changement des jeux visibles ([follow], vérifications et actions comprises), après chaque
 * vérification en arrière-plan ([fr.freedrop.app.work.CheckWorker]), et toutes les heures par Android
 * (`updatePeriodMillis`) pour les « encore X h » et les jeux terminés.
 */
class GamesWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val games = context.appContainer.repository.visibleGames
        provideContent {
            // Tant que le widget est affiché par Glance, il suit la base directement.
            val visible by games.collectAsState(initial = null)
            GlanceTheme {
                WidgetContent(visible?.let { splitGames(it, Instant.now()).current }, Instant.now())
            }
        }
    }

    companion object {
        private const val TAG = "GamesWidget"

        /** Redessine tous les widgets posés (aucun : sans effet). Une erreur est seulement journalisée. */
        suspend fun refresh(context: Context) {
            try {
                GamesWidget().updateAll(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Mise à jour du widget échouée", e)
            }
        }

        /**
         * Redessine les widgets à chaque changement de [games], tant que le processus vit : vérification (appli ou
         * arrière-plan), « Déjà récupéré » depuis l'accueil, l'historique ou une notification, boutique décochée…
         * La première valeur, au démarrage du processus, rattrape aussi un widget resté en retard.
         */
        fun follow(context: Context, scope: CoroutineScope, games: Flow<List<GameEntity>>) {
            scope.launch {
                games.distinctUntilChanged().collect { refresh(context) }
            }
        }
    }
}

/** Reçoit les demandes de mise à jour d'Android (widget posé, redimensionné, `updatePeriodMillis`). */
class GamesWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GamesWidget()
}

/** Contenu du widget ; [games] null tant que la base n'a pas été lue. */
@Composable
internal fun WidgetContent(games: List<GameEntity>?, now: Instant) {
    val context = LocalContext.current
    Column(
        GlanceModifier.fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(16.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(
            GlanceModifier.fillMaxWidth().padding(bottom = 6.dp).clickable(actionStartActivity<MainActivity>()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                context.getString(R.string.app_name),
                style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = GlanceTheme.colors.primary),
                modifier = GlanceModifier.defaultWeight(),
                maxLines = 1,
            )
            if (!games.isNullOrEmpty()) {
                Text(
                    context.resources.getQuantityString(R.plurals.widget_count, games.size, games.size),
                    style = TextStyle(fontSize = 13.sp, color = GlanceTheme.colors.onSurfaceVariant),
                    maxLines = 1,
                )
            }
        }
        when {
            games == null -> Message(context.getString(R.string.widget_loading))
            games.isEmpty() -> Message(context.getString(R.string.widget_empty))
            else -> LazyColumn(GlanceModifier.fillMaxSize()) {
                items(games, itemId = { widgetItemId(it.id) }) { game -> GameRow(game, now) }
            }
        }
    }
}

/** Id stable d'une ligne sur 62 bits (un hashCode sur 32 bits peut faire collisionner deux jeux). */
internal fun widgetItemId(gameId: String): Long =
    UUID.nameUUIDFromBytes(gameId.toByteArray(Charsets.UTF_8)).mostSignificantBits ushr 2 // ids négatifs réservés par Glance

/** Une ligne : titre et détails. La toucher ouvre la page du jeu pour l'ajouter et le marque récupéré. */
@Composable
private fun GameRow(game: GameEntity, now: Instant) {
    val context = LocalContext.current
    Column(
        GlanceModifier.fillMaxWidth()
            .padding(vertical = 5.dp)
            .clickable(actionStartActivity(WidgetClaimActivity.intent(context, game.id, game.title, game.claimTarget))),
    ) {
        Text(
            game.title,
            style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, color = GlanceTheme.colors.onSurface),
            maxLines = 1,
        )
        Text(
            context.getString(R.string.widget_game_details, game.store.shortLabel, remainingText(context.resources, game.endsAt, now)),
            style = TextStyle(fontSize = 12.sp, color = GlanceTheme.colors.onSurfaceVariant),
            maxLines = 1,
        )
    }
}

@Composable
private fun Message(text: String) {
    Text(
        text,
        style = TextStyle(fontSize = 13.sp, color = GlanceTheme.colors.onSurfaceVariant),
        modifier = GlanceModifier.padding(top = 4.dp),
    )
}
