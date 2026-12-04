# Plan — Appli Android « Jeux gratuits » (MVP)

> Document destiné à Claude Code. Le lire en entier avant de commencer.
> Avancer étape par étape (voir « Jalons ») et cocher les cases au fur et à mesure.

## 1. Contexte

Ce dépôt contient déjà une **v1 qui fonctionne** :
- `free_games.py` : récupère les jeux PC gratuits à garder (Epic, GOG, Steam, Amazon Prime/Luna, Ubisoft) et les poste sur Discord ;
- `.github/workflows/jeux-gratuits.yml` : lance le script chaque jour ;
- `seen.json` : mémoire des jeux déjà notifiés.

**Règle absolue : ne pas modifier, déplacer ni casser la v1.** L'appli Android vit
entièrement dans le dossier `android/` et a son propre workflow GitHub.

L'utilisateur a **un téléphone Xiaomi** (MIUI / HyperOS) et **pas forcément de PC** :
l'APK doit pouvoir être construit par GitHub Actions et téléchargé depuis le téléphone.

## 2. Objectif du MVP

Une appli Android qui :
1. vérifie en arrière-plan, plusieurs fois par jour, les jeux gratuits en cours ;
2. envoie une **notification** pour chaque nouveau jeu ;
3. affiche la **liste** des jeux en cours (boutique, image, date limite) ;
4. ouvre la page du jeu dans **Chrome** (Custom Tabs) pour le récupérer en un clic,
   l'utilisateur étant déjà connecté à ses comptes dans Chrome ;
5. permet de marquer un jeu comme « récupéré » ;
6. guide l'utilisateur pour que **MIUI ne tue pas** les vérifications en arrière-plan.

### Hors périmètre (ne PAS faire)
- Récupération automatique des jeux (captchas, conditions d'utilisation, risque de bannissement).
- Connexion aux comptes dans l'appli, stockage de mots de passe, WebView de connexion.
- Serveur, comptes utilisateurs, push distant (Firebase).
- Publication sur le Play Store.

## 3. Choix techniques

| Sujet | Choix |
|---|---|
| Langage / UI | Kotlin + Jetpack Compose (Material 3) |
| Build | Gradle (Kotlin DSL), dernières versions stables d'AGP / Kotlin, version catalog `libs.versions.toml` |
| SDK | `minSdk 26`, `targetSdk` / `compileSdk` = dernier stable |
| Réseau | OkHttp + kotlinx.serialization |
| Stockage | Room (table des jeux : vus, récupérés, ignorés) + DataStore (réglages) |
| Arrière-plan | WorkManager, `PeriodicWorkRequest` toutes les 6 h, contrainte « réseau connecté » |
| Liens | `androidx.browser` Custom Tabs |
| Architecture | Simple : `data/` (sources, dépôt, base), `work/`, `ui/`. Pas de DI lourde (pas de Hilt) : un petit conteneur manuel suffit |
| Package | `fr.freedrop.app` (ex-`fr.jeuxgratuits.app`, renommé en J2) |

## 4. Sources de données

Reprendre la logique de `free_games.py` (c'est la référence fonctionnelle) :

- **Epic (officiel)** : `https://store-site-backend-static-ipv4.ak.epicgames.com/freeGamesPromotions?locale=fr&country=FR&allowCountries=FR`
  - garder les offres de `promotions.promotionalOffers[].promotionalOffers[]` où `discountSetting.discountPercentage == 0`,
    avec `startDate <= maintenant < endDate` ;
  - slug : `catalogNs.mappings[].pageSlug`, puis `offerMappings[].pageSlug`, puis `productSlug` (partie avant `/`) ;
  - URL : `https://store.epicgames.com/fr/p/{slug}`, sinon `https://store.epicgames.com/fr/free-games` ;
  - image : `keyImages` de type `OfferImageWide`, puis `DieselStoreFrontWide`, puis `Thumbnail` ;
  - id : `epic:{id}:{startDate}`.
  - Bonus si simple : afficher aussi les jeux **à venir** (`upcomingPromotionalOffers`) dans une section séparée, sans notification.
- **GamerPower** : `https://www.gamerpower.com/api/giveaways?type=game&platform=pc`
  - garder `status == "Active"` ;
  - ignorer les jeux dont `platforms` contient « Epic Games Store », sauf si le texte mentionne prime / amazon / luna ;
  - garder seulement si plateformes + titre + description contiennent : steam, gog, prime, amazon, luna, ubisoft ;
  - titre : retirer « Giveaway » ; `end_date` peut valoir `"N/A"` ;
  - id : `gp:{id}`.
- **Dédoublonnage** par titre en minuscules.
- Une source en panne ne doit jamais bloquer l'autre ni faire planter l'appli.
- Mettre un `User-Agent` explicite sur les requêtes.

## 5. Modèle de données

```
Game(
  id: String,            // clé primaire
  title: String,
  store: String,         // "Epic Games Store", "GOG", "Steam", "Amazon Prime (Luna)", "Ubisoft"
  url: String,
  imageUrl: String?,
  endsAt: Instant?,
  firstSeenAt: Instant,
  notified: Boolean,
  claimed: Boolean,
  dismissed: Boolean
)
```
Purger les jeux expirés depuis plus de 180 jours.

## 6. Écrans

1. **Accueil — « En cours »** : cartes (image, titre, boutique avec badge couleur, compte à rebours
   « encore 3 j »). Boutons : **Récupérer** (Custom Tab), **Déjà récupéré**, **Ignorer**.
   Tirer vers le bas pour rafraîchir. Section « À venir » (si fait).
2. **Historique** : jeux récupérés et expirés.
3. **Réglages** : boutiques suivies (cases à cocher), fréquence (3 h / 6 h / 12 h),
   bouton « Vérifier maintenant », bouton « Envoyer une notification de test », écran Xiaomi.
4. **Assistant de premier lancement** (3 pages max) : permission notifications (Android 13+),
   puis réglages Xiaomi (section 7), puis un rappel : « connectez-vous une fois à Epic / GOG / Amazon dans Chrome ».

Interface entièrement en français. Thème clair et sombre (couleurs dynamiques Material You si dispo).

## 7. Spécificités Xiaomi (MIUI / HyperOS) — important

MIUI tue agressivement les tâches en arrière-plan. Prévoir un écran « Fiabilité des notifications » qui :
- demande l'exemption d'optimisation de batterie (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, déclarer la permission) ;
- tente d'ouvrir l'écran **Démarrage automatique** de MIUI :
  `Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))`
  dans un `try/catch`, avec repli sur les paramètres de l'appli (`ACTION_APPLICATION_DETAILS_SETTINGS`) ;
- explique en texte simple :
  1. activer le démarrage automatique ;
  2. Économiseur de batterie : choisir « Aucune restriction » ;
  3. optionnel : verrouiller l'appli dans les applis récentes (cadenas) ;
- affiche la date de la **dernière vérification réussie**, pour que l'utilisateur voie si l'arrière-plan fonctionne.

Également : WorkManager doit être replanifié au démarrage du téléphone (comportement par défaut, à vérifier)
et après une mise à jour de l'appli.

## 8. Notifications

- Canal « Nouveaux jeux gratuits » (importance par défaut).
- Une notification par jeu (groupées si plus de 3), avec image en grand (`BigPictureStyle`) si disponible.
- Toucher la notification ouvre directement la page du jeu en Custom Tab.
  Action secondaire « Déjà récupéré ».
- Ne jamais renotifier un jeu déjà notifié.
- Notifier aussi (optionnel, réglable) 24 h avant la fin d'un jeu non récupéré.

## 9. Build et distribution sans PC

Créer `.github/workflows/android.yml` (nouveau fichier, **sans toucher** à `.github/workflows/jeux-gratuits.yml`) :
- déclenché sur `push` limité à `paths: ['android/**', '.github/workflows/android.yml']`, et à la main (`workflow_dispatch`) ;
- JDK 17 (ou celui exigé par l'AGP choisi), `gradle/actions/setup-gradle`, `working-directory: android` ;
- lance les tests unitaires puis `assembleRelease` ;
- **signature stable** : keystore encodé en base64 dans le secret `ANDROID_KEYSTORE_BASE64`,
  avec `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` et `ANDROID_KEY_PASSWORD`.
  Sans signature stable, les mises à jour de l'APK échouent sur le téléphone ;
- publie l'APK dans une **GitHub Release** (tag `android-v<versionName>`), téléchargeable depuis le téléphone ;
- `versionCode` basé sur `github.run_number`.

Documenter dans `android/README.md` (en français, pas à pas, faisable depuis un téléphone) :
générer le keystore (proposer une commande `keytool`, ou un workflow manuel `generate-keystore`
qui affiche les valeurs à copier dans les secrets), ajouter les secrets, télécharger et installer l'APK,
autoriser les sources inconnues, puis faire les réglages Xiaomi.

## 10. Structure cible du dépôt

```
/
├── free_games.py                  # v1 — ne pas toucher
├── seen.json                      # v1 — ne pas toucher
├── README.md                      # v1 — ajouter seulement une section « Appli Android » pointant vers android/README.md
├── PLAN-ANDROID.md                # ce fichier
├── .github/workflows/
│   ├── jeux-gratuits.yml          # v1 — ne pas toucher
│   └── android.yml                # nouveau
└── android/
    ├── README.md
    ├── settings.gradle.kts, build.gradle.kts, gradle/libs.versions.toml, gradlew…
    └── app/src/
        ├── main/java/fr/jeuxgratuits/app/{data,work,ui}/…
        └── test/…                 # tests des parseurs avec des JSON d'exemple
```

## 11. Jalons

Chaque jalon doit compiler et passer les tests en CI avant de passer au suivant. Un commit par jalon.

- [x] **J1 — Squelette** : projet Compose dans `android/`, écran vide, workflow `android.yml` qui produit un APK signé dans une Release.
  *Critère : l'utilisateur installe l'APK sur son Xiaomi et l'appli s'ouvre.*
- [x] **J2 — Sources** : parseurs Epic + GamerPower, dédoublonnage, tests unitaires avec fixtures JSON
  (cas : offre à 0 %, offre à −50 %, offre future, `end_date: "N/A"`, slug manquant, doublon de titre).
  Ajouts demandés après J1 :
  - **Nom FreeDrop** : renommer l'appli « Jeux gratuits » en « FreeDrop » (nom affiché, thème, `rootProject.name`,
    nom de l'APK publié, README). Package / `applicationId` : `fr.jeuxgratuits.app` → à renommer (ex. `fr.freedrop.app`) ;
    l'appli installée sera alors une nouvelle appli (désinstaller l'ancienne). La clé de signature ne change pas.
  - **CI sur les pull requests** : `android.yml` se déclenche sur `pull_request` (et `workflow_dispatch`), plus sur `push`.
- [x] **J3 — Liste** : Room + dépôt + écran « En cours », rafraîchissement, bouton Récupérer en Custom Tab.
- [x] **J4 — Arrière-plan et notifications** : WorkManager, notifications, permission Android 13+, bouton « notification de test ».
  *Critère : une notification arrive pour un nouveau jeu, puis jamais deux fois pour le même.*
- [x] **J5 — Xiaomi et premier lancement** : assistant, écran fiabilité, affichage de la dernière vérification.
- [x] **J6 — Finitions** : historique, réglages (boutiques, fréquence), rappel avant expiration, icône d'appli, README final.

## 12. Consignes de travail pour Claude Code

- Commencer par lire `free_games.py` pour reproduire exactement la logique de filtrage.
- Si le SDK Android n'est pas disponible localement, s'appuyer sur la CI GitHub pour compiler,
  et le dire à l'utilisateur.
- Garder le code simple et lisible. Pas de bibliothèques superflues.
- Après chaque jalon : résumer en 3 lignes ce qui a été fait et ce que l'utilisateur doit tester sur son téléphone.
- Ne jamais committer de keystore, de mot de passe ou d'URL de webhook.
