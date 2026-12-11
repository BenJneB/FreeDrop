# Plan — FreeDrop v3

> Document destiné à Claude Code. Le lire en entier avant de commencer, ainsi que `PLAN-V2.md` (jalons V0–V8
> terminés) et `PLAN-ANDROID.md`. Avancer jalon par jalon et cocher les cases au fur et à mesure.
> Les jalons de la v3 s'appellent **W0–W8** : les noms V0–V8 sont déjà pris par la v2.

## 1. Contexte

La v2 a terminé le cœur de l'appli : trouver les jeux gratuits (Epic, Steam, IsThereAnyDeal, GamerPower), prévenir,
suivre ce qui est récupéré, widget, mise à jour intégrée, CI stricte. La v3 ne cherche pas plus de jeux : elle trie
mieux et demande moins d'effort. Elle passe de « tous les jeux gratuits » à « ce qui m'intéresse et que je n'ai pas ».

Règles inchangées :
- **ne pas toucher à la v1 Python** (`free_games.py`, `seen.json`, `.github/workflows/jeux-gratuits.yml`) ;
- pas de récupération automatique des jeux, pas de serveur, pas de Play Store ;
- interface entièrement en français (vouvoiement), code simple, pas de bibliothèque superflue ;
- **aucun identifiant de boutique dans l'appli** (ni mot de passe Epic, Steam ou GOG). Exceptions acceptées, toutes
  facultatives : un identifiant Steam public et une clé Web API Steam (W1), et une connexion OAuth à IsThereAnyDeal
  (W7, optionnel). Ce ne sont pas des connexions aux boutiques.

## 2. Objectifs v3

1. **Moins de bruit** : ne plus proposer les jeux déjà possédés, ni les jeux mal notés ou hors sujet.
2. **Moins de dérangement** : pas de notification la nuit, résumé quotidien en option, rappel réglable.
3. **Moins de clics** : commande Epic directe, « Ignorer » depuis la notification, partage d'un jeu.
4. **Garder ses données** : statistiques des économies, export et import de l'historique.
5. **En option** : liste de souhaits IsThereAnyDeal (W7, décision au moment du jalon).

### Hors périmètre
- Promotions payantes (−90 %, moins de 2 €) : écartées par l'utilisateur le 2026-12-05.
- Récupération automatique (identifiants de boutique, contraire aux conditions d'utilisation).
- Bibliothèque Epic : pas d'API publique, donc pas de « déjà possédé » pour Epic.
- Montre, tablette, iOS, Play Store, F-Droid.
- Statistiques envoyées où que ce soit : tout reste sur le téléphone.

## 3. Constats vérifiés en W0 (2026-12-09)

Vérifiés par `curl` en local, sans donnée personnelle (profil public d'exemple de la doc Steam, SteamID
76561197960287930) ; spécification ITAD lue sur docs.isthereanydeal.com.

- **Bibliothèque Steam — vérifié.** `IPlayerService/GetOwnedGames/v1` répond 401 sans clé : la clé Web API est
  obligatoire. `ISteamUser/ResolveVanityURL` aussi (400 sans clé). L'ancien `…/games?xml=1` est **mort** (renvoie la
  nouvelle page HTML). En revanche `steamcommunity.com/id/<nom>/?xml=1` répond encore **sans clé** : `<steamID64>` et
  `<privacyState>` (`public`, `friendsonly`, `private`) → conversion du nom et message « profil privé » sans
  `ResolveVanityURL`.
- **Bibliothèque GOG — écartée.** La page `gog.com/u/<nom>` existe, mais les données de jeux
  (`/u/<nom>/games/stats`) répondent 403 sans session ; les profils GOG sont privés par défaut. Pas d'API publique.
- **Collection IsThereAnyDeal — vérifiée sur la doc.** `GET /collection/games/v1` existe, OAuth (portée `coll_read`,
  code d'autorisation **avec PKCE**, 401 sans jeton). Elle renvoie des ids ITAD (uuid), titre et type, **sans appid
  de boutique** : il faut passer par `/lookup/…` pour comparer, et elle n'est remplie que si l'utilisateur a lié ses
  profils Steam/GOG sur ITAD. Même OAuth pour la waitlist (`GET /waitlist/games/v1`, portée `wait_read`). Certaines
  portées peuvent demander une approbation d'ITAD ; l'URI de retour (schéma `freedrop://`) est à valider à
  l'inscription de l'appli.
- **Notes — vérifié, piste du plan changée.** `store.steampowered.com/appreviews/<appid>?json=1` est **mort** (302
  vers l'accueil, quel que soit le jeu). Remplaçant sans clé, par lots :
  `api.steampowered.com/IStoreBrowseService/GetItems/v1` avec `data_request.include_reviews` →
  `reviews.summary_filtered.percent_positive` et `review_count` (marche aussi pour les DLC). IsThereAnyDeal :
  `/games/info/v2` (clé API) renvoie `reviews[]` (`score`, `source`, `count`) pour les autres boutiques. Couverture
  itch.io / IndieGala / « Autres » **non vérifiée** (pas de test avec la clé ITAD de l'utilisateur) : à mesurer en W2.
- **Commande Epic directe — à moitié vérifiée.** `freeGamesPromotions` donne bien `namespace` et `id` de l'offre
  (ex. Strange Antiquities `ca2e8ee2…` / `72bd0514…`). La page `store.epicgames.com/purchase?offers=1-<ns>-<id>`
  répond 403 à `curl` (protection anti-robots). **Vérifié par l'utilisateur le 2026-12-11** : dans Chrome connecté
  sur le téléphone, la page de commande s'ouvre ; sans session Epic (navigateur d'ordinateur), erreur 400
  « Account id is missing » → en W4, garder un repli vers la fiche du jeu.
- **Sauvegarde Android — vérifié côté appli.** `allowBackup="true"` sans `dataExtractionRules` : tout est sauvegardé,
  y compris la clé ITAD, rangée dans le même DataStore `settings` que les réglages. L'exclure seule demande de la
  déplacer dans un fichier à part. Comportement réel de MIUI non vérifié (réglages système hors limites).

## 4. Choix techniques v3

- **Jeux possédés** — nouvelle colonne `owned` (AutoMigration) ; un jeu possédé n'est ni affiché sur l'accueil ni
  notifié, et va dans une section « Déjà dans votre bibliothèque » de l'historique (il ne compte pas dans le total
  économisé). La bibliothèque est relue au plus une fois par jour, dans le Worker, et à la demande dans les Réglages.
  Comparaison par appid Steam quand l'offre en a un, sinon par titre normalisé (`dedupeKey`).
- **Notes** — colonne `rating` (0–100, null = inconnue), lue une fois par jeu, à sa première apparition. Une note
  inconnue ne cache jamais un jeu. Le seuil ne touche que les **notifications** : les jeux sous le seuil restent
  affichés, avec leur note en badge.
- **Mots-clés** — liste dans DataStore, comparée au titre sans tenir compte de la casse ni des accents ; un jeu qui
  correspond est traité comme une boutique décochée (ni affiché ni notifié). Liste vide par défaut, avec des
  suggestions (« Soundtrack », « Demo », « Costume », « Wallpaper »).
- **Heures calmes** — plage réglable (22 h–8 h par défaut, désactivée par défaut). Pendant la plage, les jeux restent
  « à notifier » ; un `OneTimeWorkRequest` programmé à la fin de la plage les annonce (regroupés). Le résumé
  quotidien réutilise le même mécanisme, à heure fixe.
- **Statistiques** — calculées depuis la base (jeux récupérés), dessinées avec Compose `Canvas` : pas de
  bibliothèque de graphiques.
- **Export et import** — un fichier JSON (jeux récupérés et ignorés, réglages sauf la clé IsThereAnyDeal), écrit et
  lu avec le sélecteur de fichiers d'Android (`CreateDocument` / `OpenDocument`) : aucune permission de stockage.
- **Base** — une AutoMigration par jalon qui change le schéma, comme en v2.

## 5. Jalons

Chaque jalon compile, passe les tests et le Lint strict en local et en CI, et se termine par un test sur le
téléphone (voir §6). Un commit par jalon (fait par l'utilisateur).

- [x] **W0 — Vérifications et décisions**
  Vérifier chaque point du §3 (requêtes `curl`, en local) et l'écrire dans ce plan. Présenter à l'utilisateur, avec une
  recommandation, les choix qui en dépendent : bibliothèque Steam par clé Web API ou par la collection ITAD ; GOG
  inclus ou non ; W7 fait ou abandonné. Trancher aussi le point resté ouvert de la v2 : le type (jeu / DLC) dans
  `dedupeKey`.
  - *Décidé avec l'utilisateur (2026-12-09)* : bibliothèque Steam par **clé Web API** (comparaison exacte par appid,
    profil lu par `?xml=1`) plutôt que par la collection ITAD (OAuth + lookup + profils à lier) ; **GOG hors v3** (pas
    d'API publique, profils privés par défaut) ; **W7 abandonné** (ITAD prévient déjà de sa waitlist, et l'OAuth est le
    gros morceau) ; notes par `IStoreBrowseService/GetItems` ; clés ITAD et Steam dans un DataStore `secrets` exclu de
    la sauvegarde. Page de commande Epic validée sur le téléphone le 2026-12-11.
  - *Décidé (2026-12-09)* : le type **reste hors de `dedupeKey`**. Les sources classent une même offre différemment
    (liste DLC de Steam, « loot » de GamerPower, types d'ITAD) : l'ajouter ferait apparaître des doublons, alors que
    la fusion à tort (jeu et DLC au titre identique, même boutique) n'arrive pas en pratique. Raison écrite dans le
    KDoc de `dedupeKey`.
  *Critère : chaque ligne du §3 est marquée vérifiée ou écartée ; les choix ci-dessus sont écrits.*

- [x] **W1 — Masquer les jeux possédés**
  Réglages › « Ma bibliothèque » : identifiant Steam (nom personnalisé ou SteamID64) et clé Web API, bouton
  « Vérifier », nombre de jeux trouvés et date de la dernière lecture, message clair si le profil est privé. Colonne
  `owned`, section « Déjà dans votre bibliothèque » dans l'historique, avec « Ce n'est pas le cas » pour corriger une
  erreur de correspondance par titre. Clé Steam traitée comme la clé ITAD (jamais dans les Releases, `.env` en local).
  *Critère : un jeu offert qui est déjà dans la bibliothèque Steam n'est ni notifié ni affiché sur l'accueil.*
  - *Fait le 2026-12-09, sauf la lecture réelle* : testé sur le téléphone avec une bibliothèque simulée (2 jeux
    ajoutés à la main en base) : jeux masqués de l'accueil, section de l'historique, « Ce n'est pas le cas » gardé
    après une vérification, erreurs « clé manquante » et « clé refusée », « Oublier ». **Reste à tester avec
    l'identifiant et la clé Steam de l'utilisateur** avant de cocher.
  - *Lecture réelle faite le 2026-12-11* : 181 jeux lus (clé du build local) ; aucune des 117 offres en base n'en
    fait partie, même en correspondance approchée : rien à masquer ce jour-là, résultat juste.

- [x] **W2 — Notes et mots-clés**
  Note des joueurs (Steam, sinon IsThereAnyDeal) en badge sur les cartes ; Réglages › Notifications : « Seulement les
  jeux notés au moins » (aucun seuil par défaut, 70 %, 80 %, 90 %). Réglages › « Mots-clés exclus » : ajout, retrait,
  suggestions. Tests : seuil, note inconnue, mots-clés avec accents et casse.
  *Critère : avec un seuil de 80 %, un jeu noté 60 % s'affiche sans être notifié ; un titre contenant un mot exclu
  n'apparaît nulle part.*
  - *Fait le 2026-12-09* : notes Steam seulement (appid de l'offre, sinon recherche Steam sur le titre exact, puis
    `GetItems`), pas d'IsThereAnyDeal ; 15 des ~25 jeux affichés notés sur le téléphone. Seuil testé en test unitaire
    (notifications coupées dans « FreeDrop dev ») ; mot exclu testé sur le téléphone.

- [x] **W3 — Heures calmes, résumé, rappel réglable**
  Réglages › Notifications : heures calmes (début, fin) ; mode « Résumé quotidien » (une notification par jour, à
  l'heure choisie, qui liste les nouveaux jeux) au lieu d'une notification par jeu ; rappel avant la fin à 6, 24
  (par défaut) ou 48 h. Les rappels respectent aussi les heures calmes, sauf si la fin tombe pendant la plage (le
  rappel part alors avant la plage).
  *Critère : un jeu trouvé à 3 h du matin est annoncé à la fin des heures calmes, pas avant.*
  - *Fait le 2026-12-11* : passages programmés par WorkManager (fin de plage, 30 min avant la plage, heure du
    résumé) ; critère vérifié en test unitaire. Sur le téléphone : réglages, choix d'heure, reprogrammation et
    annulation des passages vérifiés ; notifications réelles non vues (coupées dans « FreeDrop dev »).

- [x] **W4 — Moins de clics**
  « Récupérer » d'une offre Epic ouvre la page de commande directe (si W0 l'a validée, avec repli sur la fiche du jeu) ;
  action « Ignorer » dans les notifications, à côté de « Déjà récupéré » ; bouton « Partager » sur les cartes (lien du
  jeu par le partage d'Android, URL inchangée pour les liens affiliés d'IsThereAnyDeal).
  *Critère : depuis une notification Epic, un jeu est dans la bibliothèque en deux touchers dans Chrome.*
  - *Fait le 2026-12-11* : page de commande pour les offres venues de l'API Epic (base v10, colonne `claimUrl`),
    utilisée par « Récupérer », le toucher de la notification et le widget ; offres Epic venues d'ITAD/GamerPower :
    fiche du jeu. Critère à confirmer par l'utilisateur sur une vraie notification.

- [x] **W5 — Statistiques**
  Écran « Statistiques » (depuis l'historique) : total économisé par mois (barres, 12 derniers mois) et par boutique,
  nombre de jeux récupérés, plus belle économie. Même règle de devises qu'en v2 (un dollar pour un euro, signalé).
  Accessibilité : chaque barre a une description lue par TalkBack.
  *Critère : les totaux de l'écran égalent ceux de l'historique ; graphique lisible en thème clair et sombre.*
  - *Fait le 2026-12-11* : colonne `claimedAt` (base v11 ; avant : date de première apparition). Total = même calcul
    que l'historique (test). Vu sur le téléphone en thème sombre ; thème clair non vu (réglage système), couleurs du thème.

- [ ] **W6 — Sauvegarde et export**
  Réglages › « Données » : « Exporter » (fichier JSON daté) et « Importer » (fusion : un jeu déjà en base garde l'état
  le plus avancé, récupéré l'emportant sur ignoré). Format versionné (`"version": 1`). Selon W0 : règles de sauvegarde
  Android (`dataExtractionRules`), clé IsThereAnyDeal exclue.
  *Critère : export, désinstallation, réinstallation, import → même historique et même total économisé.*

- [ ] ~~**W7 — Liste de souhaits IsThereAnyDeal (optionnel, décidé en W0)**~~ *Abandonné en W0 (2026-12-09).*
  Connexion OAuth à IsThereAnyDeal (PKCE, sans secret dans l'appli), lecture de la waitlist ; notification dédiée
  quand un jeu de la liste devient gratuit, et badge « Dans votre liste » sur l'accueil. Déconnexion dans les Réglages.
  *Critère : un jeu de la waitlist offert gratuitement déclenche sa notification dédiée.*

- [ ] **W8 — Finitions**
  README (nouvelles fonctions, captures mises à jour), relecture accessibilité, `/code-review` et `/simplify` sur
  W1–W7, revue avec l'utilisateur des choix faits seul pendant la v3.
  *Critère : README à jour, revues faites, CI verte.*

## 6. Consignes de travail pour Claude Code

- Lire `PLAN-V2.md` (choix et annexes) et `PLAN-ANDROID.md` avant de commencer.
- Après chaque jalon : résumer ce qui a été fait, ce qui reste à tester ; tester soi-même sur le téléphone via adb
  **uniquement dans l'appli et son widget**, en vérifiant avant chaque appui que FreeDrop est au premier plan.
- Noter les choix faits seul pendant un jalon ; ils seront revus ensemble en W8.
- Ne jamais committer ni afficher de clé (ITAD, Steam), de keystore, de mot de passe, de jeton ni d'URL de webhook.
- Les requêtes de vérification (W0) se font sans données personnelles de l'utilisateur dans les URL, sauf son
  identifiant Steam s'il l'a donné pour ce test.
