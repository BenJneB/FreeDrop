# Plan — FreeDrop v2

> Document destiné à Claude Code. Le lire en entier avant de commencer, ainsi que `PLAN-ANDROID.md` (v1 de l'appli,
> jalons J1–J6 terminés). Avancer jalon par jalon et cocher les cases au fur et à mesure.

## 1. Contexte

L'appli Android FreeDrop (dossier `android/`) fait le MVP prévu : vérification en arrière-plan, notifications,
liste, historique, réglages, rappel avant la fin, assistant Xiaomi. La v2 ajoute de la valeur sans changer ce socle.

Règles inchangées :
- **ne pas toucher à la v1 Python** (`free_games.py`, `seen.json`, `.github/workflows/jeux-gratuits.yml`) ;
- pas de récupération automatique des jeux, pas de connexion aux comptes, pas de serveur, pas de Play Store ;
- interface entièrement en français, code simple, pas de bibliothèque superflue.

## 2. Objectifs v2

1. **Revoir les choix** faits seul pendant J1–J6 (jalon V0).
2. **Fiabilité et qualité** : journal des vérifications, tests manquants, points reportés des revues, dépendances à jour.
3. **Distribution sans friction** : Release automatique sur `main`, mise à jour proposée dans l'appli.
4. **Plus de valeur** : plus de sources (itch.io / DRM-Free, Steam direct, IsThereAnyDeal), valeur des jeux et total
   économisé, jeux Android et DLC (en option), widget d'écran d'accueil.

### Hors périmètre
- Conversion de devises au cours du jour. Les valeurs s'affichent dans leur devise (`€` pour Epic, `$` pour GamerPower) ;
  le total économisé compte un dollar pour un euro (décidé en V5, voir ce jalon).
- Jeux consoles (PlayStation, Xbox, Switch) : pas de lien « récupérer » utile depuis le téléphone.
- Statistiques envoyées où que ce soit : tout reste sur le téléphone.

## 3. Constats de départ (vérifiés le 2026-12-03)

- **Prix Epic** — `price.totalPrice.originalPrice` (centimes) + `fmtPrice.originalPrice` (« 19,99 € »), `currencyCode` = EUR. `description` souvent vide ou égale au titre : ne pas l'afficher si c'est le titre.
- **Valeur GamerPower** — champ `worth` : « $19.99 » ou « N/A ». `description` : texte court en anglais.
- **Jeux Android** — `https://www.gamerpower.com/api/giveaways?platform=android` : ~12 offres, `type` = « Game », `platforms` « Android, iOS ».
- **DLC / loot** — `…?type=loot&platform=pc` : ~84 offres, surtout des objets de jeux free-to-play (bruit) → désactivé par défaut.
- **Epic mobile** — non présent dans `freeGamesPromotions` : **à vérifier en V5** ; sinon s'appuyer sur GamerPower `platform=android`.
- **itch.io / DRM-Free** — GamerPower liste 17 jeux PC actifs : 11 « DRM-Free », 4 itch.io, 2 Epic, 1 GOG, 1 Steam. Le filtre hérité de la v1 (Steam, GOG, Amazon, Ubisoft) en jette ~15 sur 17.
- **Steam direct** — `https://store.steampowered.com/search/results/?maxprice=free&specials=1&infinite=1&cc=fr&l=french` répond sans compte (JSON contenant du HTML : `total_count`, `results_html`) ; mélange jeux et DLC.
- **IsThereAnyDeal** — API officielle (spéc. `https://docs.isthereanydeal.com/openapi.yaml`). `/giveaways/v1` : offres gratuites toutes boutiques (titre, boutique, URL, date de fin, type game/DLC, images, DRM-free). `/deals/v2` avec `filter={"price":{"max":0}}` : promotions à 100 %. Clé obligatoire (paramètre `key` ou en-tête `ITAD-API-Key`), 1000 requêtes / 5 min. Conditions : usage personnel autorisé, citer IsThereAnyDeal, **ne pas modifier les URL** (liens affiliés), pas d'app concurrente.
- **Prime Gaming** — aucune offre Amazon chez GamerPower actuellement ; pas d'API publique sans connexion au compte.
- **Dépôt GitHub** — public → l'API `releases/latest` répond sans jeton (60 requêtes/h par IP, largement suffisant).
- **Releases** — aujourd'hui `android-v0.1.N` en pré-version, créées seulement en lancement manuel.

## 4. Choix techniques v2

- **Widget** — Jetpack Glance (`androidx.glance:glance-appwidget`), mis à jour après chaque vérification
- **Journal** — table Room `check_log` (50 dernières lignes, purge à l'insertion)
- **Mise à jour** — `GET https://api.github.com/repos/<owner>/<repo>/releases/latest`, propriétaire/dépôt injectés au build (`BuildConfig`, depuis `GITHUB_REPOSITORY` en CI) ; comparaison par `versionCode` ; téléchargement OkHttp dans le cache + `FileProvider` + installeur système (`REQUEST_INSTALL_PACKAGES`)
- **Tests** — JUnit sur la JVM comme aujourd'hui ; `Notifier` derrière une interface pour tester `GameChecker` ; test de migration Room avec Robolectric (`MigrationTestHelper`) si l'ajout reste léger, sinon test instrumenté documenté
- **Dépendances** — Dependabot (`.github/dependabot.yml`) : Gradle (dossier `android/`) et GitHub Actions, une PR groupée par semaine
- **Clé IsThereAnyDeal** — **jamais dans le dépôt ni dans les Releases.** Builds locaux (debug **et** release) : lue automatiquement depuis `android/.env` (ignoré par git, modèle `android/.env.example` suivi) ou la variable d'environnement `ITAD_API_KEY` (prioritaire), injectée en `BuildConfig.ITAD_API_KEY` ; la fonction `env()` de `app/build.gradle.kts` lit les deux, donc les variables de signature peuvent aussi aller dans ce `.env`. En CI (`CI=true`) la clé est forcée à vide, même si elle existe. Une clé saisie dans Réglages › Sources (DataStore) remplace celle du build. Sans clé : source désactivée, le reste fonctionne. Limite assumée : une clé dans un APK s'extrait ; ne pas partager l'APK local.
- **Sources multiples** — Dédoublonnage par titre normalisé + boutique ; priorité officielle (Epic, Steam) > IsThereAnyDeal > GamerPower ; une source en panne ne bloque jamais les autres (comme aujourd'hui)
- **Base** — une AutoMigration par jalon qui change le schéma (2→3, 3→4…), schémas exportés dans `android/app/schemas`

## 5. Jalons

Chaque jalon compile, passe les tests en local et en CI, et se termine par un test sur le téléphone (voir §6).
Un commit par jalon (fait par l'utilisateur).

- [x] **V0 — Revue des choix J1–J6** (décisions dans l'annexe A, 2026-12-04)
  Présenter à l'utilisateur, par thème, les choix encore ouverts (liste en annexe A) avec une recommandation chacun ;
  il tranche. Les changements retenus sont ajoutés comme tâches dans les jalons concernés de ce plan (ou dans un V1 bis).
  *Critère : chaque ligne de l'annexe A a une décision écrite.*
  Changements faits dans V0 même : A3 (paquet `.debug`), A8 (anti-rafale 5 min), A10 (récupérés toujours dans
  l'historique), A13 (récupérés jamais purgés), A14 (User-Agent avec version et URL du dépôt), A15 (Kotlin 2.5.0).

- [x] **V1 — Dette technique et tests** (2026-12-04 ; reste : rappels dans le groupe, voir la note ci-dessous)
  - Points reportés des revues (annexe B) : `enum Store`, textes en dur → `strings.xml` (vouvoiement partout),
    `HistoryViewModel`, colonne `source` en base, groupe des rappels (vérifier sur MIUI avant de retirer
    `cancelOrphanSummary`), etc.
  - Tests : `GameChecker` avec un faux `Notifier` (annonce, boutique non suivie, 1re vérification silencieuse, rappel,
    interruption à mi-affichage → seuls les jeux montrés sont marqués) ; migration Room 1→2 ; purge qui garde les
    jeux récupérés (A13, requête SQL non testée en V0).
  - Dependabot.
  *Critère : tests verts, comportement identique sur le téléphone.*
  Fait : `enum Store` (libellé gardé comme valeur en base et dans les réglages, aucune donnée à migrer) ; erreurs
  de source typées (`SourceError`) et messages de l'accueil dans `strings.xml` ; règle « à venir / terminé » unique
  (`isUpcoming` / `isExpired`) ; règles Epic de GamerPower regroupées (`storeOf`) ; repli `ACTION_VIEW` retiré et
  paquet Chrome mis en cache ; colonne `source` (base v3, AutoMigration 2→3 remplie d'après le préfixe de l'id) ;
  `HistoryViewModel` et `EmptyState` partagé ; `ClaimReceiver` sur le scope de l'appli ; `GameNotifier` (interface).
  Tests Robolectric : `GameCheckerTest` (7 cas), `GameDaoTest` (purge A13, `markNotified`), `MigrationTest` (v1 et
  v2 ouvertes par l'appli). Dependabot : `.github/dependabot.yml`.
  **Pas fait** : rappels dans le groupe au lieu de `cancelOrphanSummary` — il faut d'abord observer sur MIUI ce que
  devient un résumé de groupe vidé (≥ 4 nouveaux jeux d'un coup, puis un rappel) ; `cancelOrphanSummary` est gardé.

- [x] **V2 — Release automatique** (à confirmer à la 1re fusion sur `main`)
  `android.yml` : en plus des PR, déclenché sur `push` vers `main` (chemins `android/**`) → Release `android-v<versionName>`
  marquée « dernière version » (plus pré-version). Les PR gardent l'APK en artefact. `versionName` passe en `0.2.N`.
  Le corps de la Release contient le `versionCode` (lu par la mise à jour intégrée) et les changements (titres des commits).
  *Critère : une fusion sur `main` produit une Release installable depuis le téléphone.*
  Fait (2026-12-04) : `push` sur `main` (chemins `android/**` + le workflow) → Release `--latest` ; lancement manuel
  hors de `main` → pré-version ; corps = ligne `versionCode: N` puis « Changements » (commits sans fusion depuis la
  dernière Release publiée, 20 derniers sinon). Une Release en cours n'est plus annulée (annulation gardée pour les PR).
  **Reste à vérifier** : première fusion sur `main` (aujourd'hui « First commit » seul).

- [x] **V3 — Mise à jour intégrée** (2026-12-04 ; reste : test réel N → N+1, voir ci-dessous)
  - Vérification de la dernière Release au plus une fois par jour (dans le Worker) et via un bouton « Rechercher une
    mise à jour » dans Réglages ;
  - si plus récente : notification (canal « Mises à jour ») + bandeau dans Réglages ; « Installer » télécharge l'APK et
    ouvre l'installeur ; guider vers « Autoriser l'installation d'applis inconnues » pour FreeDrop ;
  - signature différente (ancien APK debug installé par USB sous `fr.freedrop.app`) : message clair, pas de boucle
    d'échecs. Depuis A3, l'APK de dev est un autre paquet (`fr.freedrop.app.debug`) : seul le paquet release
    cherche et installe les mises à jour (pas de bannière dans « FreeDrop dev ») ;
  - URL de l'API construite depuis `BuildConfig.GITHUB_REPOSITORY` (ajouté en V0 pour le User-Agent).
  *Critère : depuis la version N, l'appli propose et installe la N+1 sans passer par github.com.*
  Fait : paquet `update/` — `parseRelease` (ligne `versionCode: N`, APK limité à
  `github.com/<dépôt>/releases/download/`, pré-versions et Releases sans `versionCode` ignorées ; 404 = aucune
  Release = à jour) ; `UpdateChecker` (dernière version trouvée dans le DataStore, recherche du Worker au plus toutes
  les 23 h, notification une seule fois par version, retentée si elle n'a pas pu s'afficher) ; `ApkInstaller`
  (droit « applis inconnues » vérifié avant de télécharger, APK dans `cache/updates` via `FileProvider`, paquet,
  `versionCode` et empreintes de signature comparés à l'appli installée avant d'ouvrir l'installeur). Signature
  différente : bandeau explicatif, plus de bouton ni de notification pour cette version. Canal « Mises à jour de
  FreeDrop » ; la notification ouvre les Réglages (`freedrop://settings`). Réglages : bandeau en haut, section
  « Application » (version, « Rechercher une mise à jour ») ; `BuildConfig.UPDATES_ENABLED` faux dans « FreeDrop dev ».
  Tests : `UpdateCheckerTest` (9 cas). Testé sur le téléphone : APK dev seulement (section sans recherche, lien
  vers les Réglages, retour).
  **Reste à vérifier** : le parcours complet demande une Release publiée sur `main` (`releases/latest` ignore les
  pré-versions ; il n'y a aujourd'hui que des `0.1.N` en pré-version) et une version N installée signée par la CI.

- [x] **V4 — Journal des vérifications** (2026-12-04 ; reste : le critère, après une nuit)
  Écran « Journal » (depuis Fiabilité) : 50 dernières vérifications avec heure, origine (ouverture, tirer, arrière-plan,
  bouton), sources en erreur et nombre de nouveaux jeux. Sert à voir si MIUI bloque le Worker. Une ouverture
  ignorée par l'anti-rafale (A8) n'est pas une vérification : rien n'est journalisé.
  *Critère : après une nuit, le journal montre (ou non) des vérifications en arrière-plan.*
  Fait : table `check_log` (base v4, AutoMigration 3→4), `CheckLogDao.record` insère puis ne garde que les 50
  dernières ; `CheckOrigin` (OPEN, PULL, BACKGROUND, BUTTON) passé à `GameChecker.check` ; erreurs stockées en texte
  (`EPIC=http:503,GAMERPOWER=timeout`, valeur inconnue → ignorée ou `Unexpected`) ; nouveaux jeux = ids reçus absents
  de la base avant la vérification. Écran `JournalScreen` (Fiabilité › « Voir le journal des vérifications »).
  Tests : `CheckLogTest` (limite de 50, conversion des erreurs), `GameCheckerTest` (origine, panne, nouveaux jeux),
  `MigrationTest` (v3). Testé sur le téléphone (APK dev) : tirer et « Vérifier maintenant » notés, ouverture sous
  l'anti-rafale non notée, retours Journal → Fiabilité → Réglages.
  **Reste à vérifier** : une nuit avec l'APK installé, pour voir les lignes « En arrière-plan ».

- [x] **V5 — Infos et statistiques** (2026-12-04 ; reste : notification avec la valeur, voir ci-dessous)
  - Modèle : `worth` (texte affiché, ex. « 19,99 € ») + `worthCents` / `currency` quand ils sont lisibles ;
    `description` courte (masquée si vide ou égale au titre) ;
  - Accueil : valeur barrée sur la carte (« ~~19,99 €~~ gratuit »), description repliable ;
  - Historique : « Économisé : ~117,92 € » (somme des jeux récupérés, toutes boutiques même décochées (A10) ; les
    récupérés ne sont jamais purgés (A13)) ; un dollar compte pour un euro (décision de l'utilisateur, 2026-12-04) ;
  - Notification : valeur dans le texte quand elle est connue.
  *Critère : la valeur s'affiche pour Epic et GamerPower, et le total suit les jeux marqués récupérés.*
  Fait : `Worth` (texte de la source, centimes et devise ISO si lisibles) ; Epic : `price.totalPrice.originalPrice`
  + `fmtPrice.originalPrice` (rien si prix nul : offres « mystère »), GamerPower : `worth` « $X.YY » → USD, « N/A »
  ignoré, autre format affiché sans compter dans le total ; `cleanDescription` (vide ou égale au titre → rien,
  espaces insécables compris). Base v5 (AutoMigration 4→5 : colonnes `worth`, `worthCents`, `currency`,
  `description`, remplies à la vérification suivante). Accueil : « ~~19,99 €~~ **gratuit** » (TalkBack lit
  « Prix habituel 19,99 €, gratuit ») et description sur 2 lignes avec « Lire la suite » / « Réduire ».
  Historique : « Économisé : ~26,18 € » en tête, valeur sur chaque jeu récupéré. Un dollar y compte pour un euro
  (les éditeurs donnent le plus souvent le même chiffre : $19.99 / 19,99 €, plus juste qu'un cours du jour) ; le « ~ »
  et la note « Les prix en dollars sont comptés au même montant en euros. » n'apparaissent que si des dollars y
  sont ; une autre devise resterait à part (« + 5,00 £ »).
  Notification : « Gratuit sur Steam au lieu de $9.99 ». Tests : parseurs, `parseWorth`, `savings`,
  `formatMoney`, `mergeFetch`, `MigrationTest` (v4 ; le test crée maintenant toutes les tables du schéma).
  Testé sur le téléphone (APK dev) : migration, valeur et description Epic / GamerPower, « Lire la suite »,
  total à deux devises qui suit « Déjà récupéré » / « Annuler ».
  **Epic mobile** (constat de §3) : vérifié, `freeGamesPromotions` ne renvoie que des jeux PC (aucune catégorie ni
  étiquette mobile) → V6 s'appuie sur GamerPower `platform=android`.
  **Reste à vérifier** : la notification avec la valeur, au prochain nouveau jeu.

- [x] **V6 — Plus de jeux et de sources** (2026-12-04 ; reste : IsThereAnyDeal avec une vraie clé, bonus OAuth non fait)
  - **Boutiques « petites »** : itch.io, IndieGala et autres offres DRM-Free (déjà reçues de GamerPower, aujourd'hui
    jetées) deviennent des boutiques cochables dans Réglages, désactivées par défaut ; badge « DRM-Free ».
    Pas de connexion dans l'appli : comme pour Epic ou Steam, la récupération se fait dans Chrome avec le compte de la
    boutique. L'étape « Comptes » de l'assistant et les Réglages listent ces boutiques avec un lien « Créer un compte ».
  - **Steam direct** : nouvelle source (recherche officielle des promotions à 100 %), plus complète et plus rapide que
    GamerPower pour Steam ; ne garder que les jeux (DLC seulement si « DLC et objets » est activé) ; tests avec une
    réponse d'exemple.
  - **IsThereAnyDeal** (si une clé est saisie, voir annexe C) : `/giveaways/v1` (toutes boutiques, avec boutique, date
    de fin, type et images) + `/deals/v2` filtré sur prix 0 ; URL gardées telles quelles ; mention « Données
    IsThereAnyDeal » dans Réglages › Sources.
  - **Réglages › Sources** : liste des sources avec leur état (dernière réponse, erreur), champ de la clé IsThereAnyDeal.
  - **Types de contenus** : Jeux PC (activé), Jeux Android (désactivé : GamerPower `platform=android`, Epic mobile si
    une source existe), DLC et objets (désactivé : GamerPower `type=loot`, Steam et IsThereAnyDeal type DLC).
  - **Filtre par boutique** (demandé le 2026-12-04) : barre toujours visible en bas de l'accueil « Epic · Prime ·
    Ubisoft · Autres » ; toucher une boutique n'affiche que ses jeux (encore une fois : tous), « Autres » ouvre l'écran
    « Boutons de la barre » : toutes les boutiques, jusqu'à 3 cochées, qui remplacent Epic / Prime / Ubisoft (choix
    mémorisé). *(Corrigé le 2026-12-04 : d'abord compris comme des liens vers les pages des boutiques, puis « Autres »
    comme un menu des boutiques présentes.)*
  - **Prime Gaming** : pas de source possible sans compte ; c'est le premier raccourci de la rangée ci-dessus
    (« Voir les jeux Prime Gaming »), avec rappel mensuel facultatif.
  - **Choix des boutiques dans l'assistant** (demandé le 2026-12-04) : nouvelle étape « Quelles boutiques suivez-vous ? »
    au premier lancement, mêmes cases que Réglages › Boutiques suivies (les petites boutiques décochées par défaut).
    Les installations existantes qui ont déjà terminé l'assistant ne la revoient pas.
  - Dédoublonnage multi-sources (voir §4) ; ids préfixés par source (`steam:`, `itad:`) ; colonne `source` en base.
  - *Bonus si simple* : connexion **OAuth à IsThereAnyDeal** (scope `coll_read`) pour masquer les jeux déjà possédés
    (collection Steam/GOG liée à IsThereAnyDeal). Seule exception à « pas de connexion aux comptes » : ce n'est pas un
    compte de boutique. À confirmer avec l'utilisateur avant de commencer.
  *Critère : avec toutes les sources et boutiques activées, l'accueil montre les offres itch.io, Steam et
  IsThereAnyDeal sans doublon ; sans clé IsThereAnyDeal, tout le reste fonctionne.*
  Fait : `Store` + `GOOGLE_PLAY`, `ITCH`, `INDIEGALA`, `OTHER` (petites boutiques décochées par défaut : réglages
  `shown_stores` en plus de `hidden_stores`) ; `Kind` (GAME, ANDROID, DLC ; réglage `kinds`, jeux PC seuls par
  défaut). Sources par ordre de priorité Epic, Steam, IsThereAnyDeal, GamerPower : Steam = recherche
  `specials=1&maxprice=free` (`category1=998` jeux, `21` DLC), HTML lu par regex, ni date de fin ni description ;
  IsThereAnyDeal = `/giveaways/v1` + `/deals/v2` (`price.max=0`, `country=FR`), clé en en-tête `ITAD-API-Key`,
  URL gardées ; GamerPower = 3 listes (PC, Android, objets), une liste en panne = source en panne. Toutes les listes
  sont lues quels que soient les réglages (filtre à l'affichage et aux notifications, comme les boutiques).
  Dédoublonnage par titre normalisé + boutique (`dedupe`, source prioritaire complétée par les autres : date de fin,
  prix…) ; en base, une offre reprise par une autre source garde l'état de l'ancienne ligne (pas de 2ᵉ notification)
  et un doublon n'est pas réaffiché quand la source prioritaire est en panne. Base v6 (AutoMigration 5→6 : `kind`,
  `drmFree`, `check_log.allFailed`). Clé ITAD : `android/.env` (modèle `.env.example`) ou variable d'environnement,
  vide si `CI=true`, remplaçable dans Réglages › Sources. Réglages : petites boutiques + « Créer un compte », Types
  de contenus, Sources (dernière réponse / panne, clé, « Données IsThereAnyDeal »), rappel mensuel Prime Gaming
  (désactivé par défaut, 1ʳᵉ vérification du mois). Assistant : étape « Quelles boutiques suivez-vous ? » (4 étapes)
  et liens « Créer un compte ». Accueil : badges DRM-Free / Android / DLC, barre de filtres fixe (Epic / Prime / Ubisoft par défaut, noms courts) + « Autres » pour choisir ses 3 boutons
  (DataStore `bar_stores`).
  Tests : `MoreSourcesTest` (Steam réel, ITAD d'après la spéc, GamerPower, dédoublonnage, clé en en-tête),
  `MergeFetchTest`, `UserPrefsTest`, `AppSettingsTest` (boutons de la barre), `GameCheckerTest` (type non coché, rappel Prime),
  `MigrationTest` (v5). Testé sur le téléphone (APK dev) : migration, accueil, filtres et choix des boutons, Réglages, itch.io et
  jeux Android cochés puis décochés.
  **Reste à vérifier** : IsThereAnyDeal avec une vraie clé (aucune clé disponible : parseurs écrits d'après
  `openapi.yaml`, format du filtre `price` non vérifié) ; nouvelle étape de l'assistant (vue seulement à une
  première installation) ; rappel Prime Gaming réel. **Bonus OAuth non commencé** (à confirmer avec l'utilisateur).

- [x] **V7 — Widget d'écran d'accueil** (2026-12-04 ; reste : mise à jour après une vérification en arrière-plan)
  Widget redimensionnable : jeux en cours (titre, boutique, « encore 3 j »), toucher un jeu = page du jeu (Custom Tab),
  toucher l'en-tête = appli. Mis à jour après chaque vérification et chaque changement d'état d'un jeu.
  *Critère : le widget suit l'appli sans l'ouvrir, y compris après une vérification en arrière-plan.*
  Fait (2026-12-04, branche v2.2) : Glance 1.2.0 (`widget/GamesWidget.kt`, `res/xml/games_widget_info.xml`),
  « Jeux gratuits en cours » 3×2 redimensionnable : en-tête « FreeDrop · N jeux » (→ appli), une ligne par jeu pas
  encore ajouté (titre, boutique en nom court, « encore 3 j ») ; **toucher un jeu = l'ajouter** (demandé le
  2026-12-04) : page du jeu (Custom Tab) + jeu marqué récupéré, qui sort du widget (`WidgetClaimActivity`, activité
  invisible ; « Annuler » dans l'historique) ; messages « Chargement… » / « Aucun jeu gratuit en ce moment. ». Mêmes jeux que l'accueil (boutiques et types suivis, ni
  récupérés ni ignorés), sans le filtre de la barre du bas. Mises à jour : le widget suit la base tant que Glance
  l'affiche ; `GamesWidget.follow` (lancé au démarrage du processus) le redessine à chaque changement des jeux
  visibles (vérification, récupéré / ignoré depuis l'accueil, l'historique ou une notification, réglages) ;
  `CheckWorker` le redessine aussi avant de rendre la main ; `updatePeriodMillis` = 1 h pour le temps restant.
  `remainingText` déplacé dans `Formats.kt` (accueil et widget). Tests : `GamesWidgetTest`
  (`glance-appwidget-testing`). Corrigé au passage : `MoreSourcesTest` instable (liste d'en-têtes remplie en
  parallèle).
  **Aussi en V7 (demandés le 2026-12-04)** : Google Play et le type « Jeux Android » retirés (liste GamerPower
  Android plus lue ; base v7 : migration 6→7 qui supprime ces jeux, schéma inchangé) ; offres itch.io vérifiées sur
  leur page (GamerPower annonçait « Lonely in the Winter » et « Ba Bị », payants) : écartées si un prix s'affiche,
  gardées si promotion à 100 %, prix libre ou page illisible (`ItchCheck.kt`).
  Testé sur le téléphone (widget posé par Claude, autorisé) : affichage, en-tête → appli, jeu → page Epic + récupéré
  + widget mis à jour (14 → 13 jeux), « Déjà récupéré » dans l'appli → widget mis à jour, migration v7, itch.io
  (seuls Rulebound et Dual Chroma restent). **Reste à vérifier** : mise à jour après une vérification en
  arrière-plan (Worker), passage d'une heure (`updatePeriodMillis`).

- [x] **V8 — Finitions**
  README (`android/README.md`) : mise à jour intégrée, widget, journal, types de contenus ; captures d'écran ;
  relecture accessibilité (descriptions des images, tailles de police) ; `/code-review` et `/simplify` sur V1–V7.
  Fait (2026-12-04) : README réécrit (assistant en 4 étapes, accueil et barre de filtres, widget, historique et total,
  Réglages, journal, mises à jour, sources, build local) ; captures dans `android/docs/` (accueil, historique, réglages,
  widget ; prises le 2026-12-05 sur le téléphone, barres système retirées).
  `/code-review --fix` sur `dev...HEAD` : `mergeFetch` garde date de fin / prix / description / image de l'ancienne
  ligne quand la source qui répond ne les donne pas ; `markNotified` / `markReminded` par paquets de 500 ids (limite
  SQLite d'Android ≤ 10) ; id de ligne du widget sur 62 bits ; filtre de la barre gardé après recréation du
  processus ; pages itch.io en `Accept: text/html`, annulation relancée ; repli `ACTION_VIEW` rétabli dans
  `openInBrowser` ; ouverture des Réglages par notification consommée pendant l'assistant. **Non corrigé** : un DLC et
  un jeu de même titre sur la même boutique sont dédoublonnés (le type n'est pas dans `dedupeKey` : l'ajouter
  recréerait des doublons si IsThereAnyDeal et GamerPower classent la même offre différemment) — à trancher.
  `/simplify` : `Shortcuts.kt` supprimé (`filteredBy` dans `HomeViewModel.kt`, `PRIME_GAMING_URL` dans `Notifier`,
  chaîne `bar_other`) ; `Notifier.notifySimple` / `browserIntent` ; `AppContainer.claimInBackground` (notification et
  widget) ; `Worth.parsed` (Steam et GamerPower) ; `UpdateChecker` prend un `HttpGet` ; pages itch.io lues 4 à la fois ;
  `SwitchRow` ; `EmptyState` sans paramètre mort ; champ GamerPower `type` retiré ; `RefreshResult` sans valeurs par
  défaut. Reportés : voir annexe B (V8).
  Accessibilité : polices toutes en `sp` (widget compris), images décoratives (`contentDescription = null`, titre lu
  juste après), prix barré déjà lu « Prix habituel … » ; ajoutés : titres (`heading`) des sections, des cartes et de
  l'assistant pour la navigation par titres de TalkBack, barre de filtres défilable si la police est grande.
  **CI (demandé le 2026-12-04)** : jobs séparés « Tests unitaires » et « Android Lint » en parallèle, « APK et
  Release » seulement s'ils passent (`needs`) ; rapport HTML joint en cas d'échec ; Lint strict (`warningsAsErrors`,
  exceptions dans `app/lint.xml`, versions de dépendances laissées à Dependabot) ; avertissements Kotlin = erreurs
  quand `CI=true`. ktlint essayé puis écarté pour l'instant : ~600 écarts avec le style du projet, `ktlintFormat`
  donne des coupures médiocres (à trancher : reformater tout le code ou s'en passer).
  **Corrigé (2026-12-05)** : une offre reprise par une autre source (GamerPower → IsThereAnyDeal) laissait l'ancienne
  ligne « plus proposée » : le jeu, encore en cours, apparaissait aussi dans « Terminés » (et deux fois dans
  « Récupérés » s'il l'était). `mergeFetch` supprime désormais la ligne remplacée, ainsi que les anciennes lignes
  terminées non récupérées d'une offre de nouveau proposée (`Merge.deletedIds`, `GameDao.deleteAll`).
  **Ajouts (2026-12-05, demandés après V8)** : « Récupérer tout » sur l'accueil filtré (carte : pages ouvertes une à
  une, l'utilisateur revenant toucher « Ouvrir » — pas d'enchaînement automatique, qui empêcherait d'arrêter — puis
  « Marquer les N jeux récupérés » avec Annuler) ; notification discrète (canal « Sources en panne », importance
  faible) pour une source sans réponse depuis 24 h, une fois par panne, pas pour « pas de réseau » ni quand aucune
  source ne répond ; boutique d'une offre IsThereAnyDeal sans boutique déduite de l'hôte du lien ; cache Gradle
  écrit aussi par les PR (`cache-read-only: false`). Widget « tronqué » : pas un bug, la liste défile (vérifié).
  ktlint : écarté (voir plus haut).
  **Reste** : test avec une grande taille de police (réglage système : à faire par l'utilisateur).

## 6. Consignes de travail pour Claude Code

- Lire `PLAN-ANDROID.md` (choix et structure existants) avant de commencer.
- Après chaque jalon : résumer ce qui a été fait, ce qui reste à tester ; tester soi-même sur le téléphone via adb
  **uniquement dans l'appli**, en vérifiant avant chaque appui que FreeDrop est au premier plan.
- Noter les choix faits seul pendant un jalon ; ils seront revus ensemble à la fin de la v2 (comme pour V0).
- Ne jamais committer de keystore, de mot de passe, de jeton ni d'URL de webhook.

## Annexe A — Choix J1–J6 à trancher en V0

Choix encore discutables (les autres sont considérés comme acquis). Pour chacun : garder, changer, ou à revoir plus tard.

| Choix actuel | Décision (V0, 2026-12-04) |
|---|---|
| **A1 · CI** — Workflow seulement sur PR et lancement manuel (rien à la fusion) | **Changé** : Release auto sur `main` (V2) |
| **A2 · Signature** — Clé et alias `jeuxgratuits` gardés après le renommage en FreeDrop | **Gardé** (alias invisible, changer de clé obligerait à désinstaller) |
| **A3 · Installation** — APK de développement signé debug (incompatible avec l'APK de la CI : désinstaller pour changer) | **Changé (V0)** : build debug en `fr.freedrop.app.debug`, nommé « FreeDrop dev », installé **à côté** de l'APK release (données séparées) ; tests adb autorisés sur les deux paquets |
| **A4 · Notifications** — 1re vérification silencieuse : aucun jeu du moment notifié ni rappelé à l'installation | **Gardé** |
| **A5 · Notifications** — Jeux à venir notifiés seulement quand ils démarrent (pas d'« annonce » à l'avance) | **Gardé** |
| **A6 · Notifications** — Rappel 24 h activé par défaut, canal à part, remplace la notification du jeu | **Gardé** |
| **A7 · Notifications** — Recocher une boutique n'annonce pas ses offres en cours (marquées sans notification) | **Gardé** |
| **A8 · Arrière-plan** — Vérification à chaque ouverture de l'appli, en plus du Worker ; Worker toutes les 6 h par défaut, 1er passage après une période | **Gardé + anti-rafale (V0)** : pas de vérification automatique à l'ouverture si la dernière réussie a moins de 5 min ; tirer pour rafraîchir et « Vérifier maintenant » forcent toujours |
| **A9 · Arrière-plan** — « Vérification réussie » = au moins une source a répondu | **Gardé** (détail par source en V4 et V6) |
| **A10 · Réglages** — Boutiques décochées : masquées partout (accueil, historique, notifications) mais gardées en base | **Changé en partie (V0)** : accueil et notifications filtrés ; les jeux **récupérés** restent dans l'historique (et dans le total de V5) quelle que soit la boutique |
| **A11 · Navigation** — Navigation maison (enum + `BackHandler`) plutôt que `navigation-compose` | **Gardé** (à revoir seulement si des liens profonds deviennent nécessaires) |
| **A12 · Liens** — Custom Tab forcé sur Chrome s'il est installé (navigateur Mi par défaut sur Xiaomi) | **Gardé** |
| **A13 · Base** — Purge des jeux terminés après 180 jours (l'historique et les statistiques de V5 ne remontent pas plus loin) | **Changé (V0)** : les jeux récupérés ne sont jamais purgés ; les autres le sont après 180 jours |
| **A14 · Réseau** — User-Agent « FreeDrop/1.0 (Android) » sans URL du dépôt ; une fiche GamerPower sans URL est ignorée | **Changé (V0)** : User-Agent `FreeDrop/<versionName> (Android; +https://github.com/<owner>/<repo>)`, dépôt dans `BuildConfig.GITHUB_REPOSITORY` (variable `GITHUB_REPOSITORY` en CI, `BenJneB/FreeDrop` par défaut), réutilisé par la mise à jour de V3 ; fiches sans URL toujours ignorées |
| **A15 · Dépendances** — Kotlin 2.4.21 gardé alors que 2.5.0 est sortie | **Changé (V0)** : Kotlin 2.5.0 ; Dependabot (V1) suit ensuite |

## Annexe B — Points reportés des revues (/simplify et /code-review)

- Boutique en `enum Store` au lieu de chaînes (badge, réglages, filtres).
- Erreurs de source typées ; textes en dur de `HomeViewModel` et `CustomTabs` vers `strings.xml` (et vouvoiement).
- Classement en cours / à venir fait deux fois (parseur Epic et `splitGames`).
- Règles de rejet Epic éparpillées dans `GamerPowerParser`.
- Repli `ACTION_VIEW` de `CustomTabs` probablement inutile ; paquet Chrome recherché à chaque notification (cache).
- Colonne `source` en base au lieu de déduire la source du préfixe de l'id.
- `HistoryViewModel` (l'historique est le seul écran sans ViewModel) ; `EmptyState` partagé avec l'historique.
- Rappels dans le groupe de notifications au lieu de `cancelOrphanSummary` (vérifier le comportement sur MIUI).
- 1re vérification silencieuse détectée via la date de vérification (alternative « base vide » écartée : risque si la purge vide la base).
- Coroutine du `ClaimReceiver` : utiliser un scope d'application partagé.

- **Reportés de V8 (/simplify)** : identité métier (`dedupeKey`) en colonne pour simplifier `mergeFetch` (migration)
  et une seule fonction « compléter ce qui manque » (`dedupe` / `mergeFetch`) ; `lastSeenAt` réécrit à chaque
  vérification (toutes les lignes, et le widget redessiné même sans changement) ; widget redessiné par trois
  mécanismes (`provideContent`, `follow`, `CheckWorker`) et `follow` lancé même sans widget posé ; listes d'une même
  source lues en série ; verdict itch.io non mémorisé (pages relues à chaque vérification) ; flux `visibleGames`
  partagé (`shareIn`) ; un seul `edit` DataStore par vérification ; planification du Worker à chaque démarrage du
  processus ; règle « ITAD sans clé » à quatre endroits (`enabledSources`) ; filtre de la barre dans le ViewModel ;
  reconnaissance des boutiques commune à ITAD et GamerPower (mots-clés sur `Store`) ; helper `logFailure` pour les
  8 `try/catch` qui journalisent ; `formatPrice` d'ITAD vs `formatMoney` (changerait « $19.99 » en « 19,99 $US ») ;
  `SourcesOutcome` commun à `FetchResult` / `RefreshResult`.

## Annexe C — Obtenir une clé IsThereAnyDeal

1. Créer un compte sur https://isthereanydeal.com et **vérifier l'adresse e-mail** (limites plus hautes).
2. Aller sur https://isthereanydeal.com/apps/my/ et enregistrer une application (nom : « FreeDrop (usage personnel) »).
   La clé d'API (et des identifiants OAuth, inutiles sauf pour le bonus de V6) est générée tout de suite.
3. Copier `android/.env.example` en `android/.env` et y mettre `ITAD_API_KEY=<la clé>` (une ligne `CLE=valeur`).
   Chaque build local (`./gradlew assembleRelease` comme `assembleDebug`) l'embarque automatiquement ; vérification :
   Réglages › Sources affiche « clé fournie par le build ». Sans `.env` : `export ITAD_API_KEY=…`, ou coller la clé
   dans Réglages › Sources (utile pour l'APK des Releases, qui n'en contient pas).
4. Ne jamais mettre la clé dans le dépôt, un secret GitHub utilisé par les Releases, ni une capture d'écran ; ne pas
   partager l'APK construit en local (la clé s'en extrait).

Consommation : environ 2 requêtes par vérification (giveaways + deals), très loin de la limite de 1000 / 5 min.
Conditions d'utilisation : usage personnel autorisé ; citer IsThereAnyDeal ; ne pas modifier les données ni les URL.
