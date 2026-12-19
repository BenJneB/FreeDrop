# 📱 FreeDrop — appli Android

L'appli est construite par GitHub Actions (workflow **FreeDrop Android**) et publiée dans les
**Releases** du dépôt : pas besoin d'Android Studio pour l'installer.

FreeDrop vérifie plusieurs fois par jour les jeux PC offerts (Epic Games Store, Steam, GOG, Amazon Prime Gaming,
Ubisoft et, en option, itch.io, IndieGala et d'autres boutiques), envoie une notification pour chaque nouveau jeu et
ouvre sa page dans Chrome pour le récupérer en un clic. Elle peut masquer les jeux que vous avez déjà sur Steam,
filtrer par note des joueurs ou par mots exclus, se taire la nuit et compter ce que vous avez économisé. Elle ne se
connecte jamais à vos comptes de boutique et ne récupère rien toute seule.

| Accueil | Historique | Réglages | Widget |
|---|---|---|---|
| ![Accueil : jeux en cours, valeur barrée, barre de filtres](docs/accueil.png) | ![Historique : jeux terminés sans être récupérés](docs/historique.png) | ![Réglages : boutiques, types, sources](docs/reglages.png) | ![Widget d'écran d'accueil](docs/widget.png) |

> **Ancienne appli « Jeux gratuits »** : FreeDrop est une nouvelle appli (`fr.freedrop.app`). Désinstallez
> « Jeux gratuits » avant ou après avoir installé FreeDrop ; la clé de signature, elle, ne change pas.

## 1. Créer la clé de signature (une seule fois)

Chaque APK doit être signé avec **la même clé**, sinon le téléphone refuse les mises à jour.
Gardez le fichier `.jks` et ses mots de passe en lieu sûr (gestionnaire de mots de passe) :
si vous les perdez, il faudra désinstaller l'appli pour installer les versions suivantes.

**Sur un PC** (Java installé) :
```sh
keytool -genkeypair -v -keystore jeux-gratuits.jks -alias jeuxgratuits \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Jeux gratuits"
base64 -w0 jeux-gratuits.jks > jeux-gratuits.jks.b64
```
Choisissez un mot de passe quand `keytool` le demande (le même pour la clé et le fichier, c'est plus simple).

**Depuis le téléphone, sans PC** : installez l'appli [Termux](https://f-droid.org/packages/com.termux/)
(depuis F-Droid), puis tapez `pkg install openjdk-21` et les deux commandes ci-dessus.
Copiez le contenu de `jeux-gratuits.jks.b64` avec `termux-clipboard-set < jeux-gratuits.jks.b64`
(paquet `termux-api`) ou ouvrez-le dans un éditeur.

Ne mettez **jamais** le fichier `.jks` ni les mots de passe dans le dépôt.

## 2. Ajouter les secrets dans GitHub

Dans le dépôt : **Settings › Secrets and variables › Actions › New repository secret**, quatre fois :

| Name | Secret |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | le contenu de `jeux-gratuits.jks.b64` (une longue ligne) |
| `ANDROID_KEYSTORE_PASSWORD` | le mot de passe du fichier |
| `ANDROID_KEY_ALIAS` | `jeuxgratuits` |
| `ANDROID_KEY_PASSWORD` | le mot de passe de la clé (le même, si vous n'en avez choisi qu'un) |

## 3. Construire l'APK

Le workflow se lance tout seul sur chaque **pull request** qui modifie le dossier `android/`. Deux contrôles
tournent en parallèle, dans des jobs séparés :
- **Tests unitaires** (`./gradlew testDebugUnitTest`) ; en CI, un avertissement du compilateur Kotlin fait aussi
  échouer ;
- **Android Lint** (`./gradlew lintDebug`), en mode strict : le moindre avertissement fait échouer (exceptions
  dans `app/lint.xml` ; les versions des dépendances sont laissées à Dependabot).

Le cache Gradle (Gradle, plugins, dépendances) est aussi enregistré par les PR : les pushs suivants et les relances
le retrouvent au lieu de tout retélécharger.

En cas d'échec, le rapport HTML est joint au passage (`rapport-tests` ou `rapport-lint`). Si les deux passent, le
job **APK et Release** dépose l'APK dans les **artefacts** du passage (fichier zip, visible une fois connecté à
GitHub).

Chaque **fusion sur `main`** qui modifie `android/` publie une Release `android-v0.2.N` contenant
`freedrop-0.2.N.apk`, marquée « dernière version ». Son texte donne le `versionCode` (lu par la mise à jour
intégrée) et les titres des commits depuis la Release précédente.

**Relancer** :
- un passage qui a échoué (par exemple une panne réseau en téléchargeant les dépendances) : sur la page du passage,
  bouton **Re-run failed jobs** (seulement les jobs en échec) ou **Re-run all jobs** ; en ligne de commande,
  `gh run rerun <id> --failed` ;
- les contrôles sur n'importe quelle branche, sans PR : onglet **Actions › FreeDrop Android › Run workflow**, en
  choisissant la branche. Rien n'est publié, sauf si **Publier une Release** est coché : la Release est alors marquée
  « pré-version » (et « dernière version » si c'est `main`).
Sans les secrets, l'APK est seulement disponible dans les artefacts du passage, signé avec une clé de debug :
il s'installe, mais ne pourra pas être mis à jour par les versions signées.

## 4. Installer sur le téléphone

1. Sur le téléphone, ouvrez le dépôt sur github.com, puis **Releases**, et téléchargez le dernier `.apk`.
2. Ouvrez le fichier téléchargé. Android demande d'**autoriser l'installation d'applis inconnues**
   pour Chrome (ou le gestionnaire de fichiers) : acceptez, puis revenez en arrière et touchez **Installer**.
3. Sur Xiaomi, l'analyse de sécurité de MIUI / HyperOS peut s'afficher : touchez **Installer quand même**.

Ensuite, **FreeDrop se met à jour toute seule** (voir « Mises à jour » plus bas) : plus besoin de repasser par
github.com.

## 5. Premier lancement et réglages Xiaomi

Au premier lancement, un assistant en quatre étapes :
1. **Notifications** : touchez « Autoriser les notifications » (Android 13 et plus).
2. **Arrière-plan** : sur Xiaomi (MIUI / HyperOS), le système arrête les applis en arrière-plan ; sans ces réglages,
   aucune vérification n'a lieu et aucune notification n'arrive :
   - **Démarrage automatique** : activez FreeDrop dans la liste ;
   - **Batterie** : choisissez « Pas de restriction » (« Aucune restriction » sur les anciens MIUI) ;
   - facultatif : dans les applis récentes, appui long sur FreeDrop → cadenas.
3. **Boutiques** : cochez celles que vous suivez (les petites boutiques sont décochées par défaut).
4. **Comptes** : connectez-vous une fois dans **Chrome** aux boutiques suivies (Epic Games, GOG, Steam, Amazon,
   Ubisoft…) ; des liens « Créer un compte » sont proposés pour les petites boutiques.

Ces réglages restent accessibles dans **⋮ › Réglages › Appli › Fiabilité des notifications**. Cet écran affiche aussi la date
de la dernière vérification réussie, et celle de la dernière faite en arrière-plan : si cette dernière date de plus
d'une journée, le téléphone bloque FreeDrop, refaites les réglages.

## 6. Utilisation

- **Accueil** : les jeux gratuits du moment, du plus urgent au moins urgent, puis les jeux Epic **à venir**.
  Chaque carte donne la boutique, le temps restant, la valeur habituelle barrée (« ~~19,99 €~~ gratuit ») et une
  courte description (« Lire la suite »). Badges **DRM-Free** et **DLC** quand c'est le cas, et la **note des
  joueurs Steam** (« 87 % positifs ») quand elle est connue.
  Tirez vers le bas pour vérifier à nouveau (l'appli vérifie aussi à l'ouverture, au plus toutes les 5 min).
  - **Récupérer** ouvre la page du jeu dans Chrome ; pour une offre Epic, directement la **page de commande** (il
    reste à toucher « Passer la commande ») ;
  - **Déjà récupéré** et **Ignorer** retirent le jeu de la liste (avec « Annuler » juste après) ;
  - **Partager** (à droite du titre) envoie le lien du jeu par le partage d'Android.
  - **Barre du bas** : un bouton par boutique qui a des offres en ce moment, avec leur nombre (« Epic (2) »),
    toujours dans le même ordre ; le toucher n'affiche que les jeux de cette boutique (encore une fois : tous).
  - **Récupérer tout** : avec une boutique choisie dans la barre et au moins 2 jeux, une carte en haut de la liste
    ouvre leurs pages une à une (revenez dans FreeDrop et touchez « Ouvrir » pour la suivante, ou « Arrêter »),
    puis propose de les marquer tous récupérés.
- **Notifications** : une par nouveau jeu, avec sa valeur quand elle est connue (« Gratuit sur Steam au lieu de
  $9.99 ») ; jamais deux fois pour le même jeu, et pas pour les jeux déjà en cours au tout premier lancement.
  La toucher ouvre la page du jeu (page de commande pour Epic) ; les actions « Déjà récupéré » et « Ignorer » le
  marquent sans ouvrir l'appli. Un **rappel** arrive 24 h (ou 6 h, ou 48 h) avant la fin d'un jeu pas encore
  récupéré. Avec les **heures calmes**, rien n'arrive pendant la nuit ; avec le **résumé quotidien**, une seule
  notification par jour liste les nouveaux jeux (voir Réglages › Alertes). Une source qui ne répond plus depuis **24 h** (clé IsThereAnyDeal
  expirée, panne) est signalée par une notification discrète, une fois par panne ; la toucher ouvre les Réglages.
  Nouveaux jeux, rappels, sources en panne et mises à jour ont chacun leur catégorie dans les réglages de
  notifications d'Android.
- **Widget** (appui long sur l'écran d'accueil du téléphone › Widgets › FreeDrop « Jeux gratuits en cours ») :
  les jeux en cours pas encore ajoutés, avec leur boutique et le temps restant ; redimensionnable. **Toucher un jeu
  ouvre sa page et le marque comme récupéré** (il sort du widget ; « Annuler » dans l'historique si c'était une
  erreur, tant que l'offre n'est pas terminée). Toucher l'en-tête ouvre l'appli. Le widget se met à jour après chaque vérification, même en
  arrière-plan, et toutes les heures pour le temps restant.
- **⋮ › Historique** : en tête, un **filtre par boutique** (boutiques présentes dans l'historique), le **total
  économisé** (somme des jeux récupérés, de la boutique filtrée s'il y en a une ; un dollar y compte pour un euro,
  d'où le « ~ ») et le lien **Voir les statistiques** ; puis les jeux récupérés (« Annuler » pour les remettre dans
  la liste, tant que l'offre n'est pas terminée), ignorés encore en cours (« Rétablir »), déjà dans votre bibliothèque Steam (« Ce n'est pas le cas » si
  FreeDrop s'est trompé), et terminés sans avoir été récupérés. Les jeux récupérés sont gardés pour toujours, les
  autres oubliés 180 jours après leur fin.
- **Statistiques** (depuis l'historique) : nombre de jeux récupérés, total économisé, barres des 12 derniers mois
  (chaque barre est lue par TalkBack), économie par boutique et plus belle économie. Montants en euros, un dollar
  comptant pour un euro ; une autre devise n'apparaît que dans le total.
- **⋮ › Réglages**, en quatre onglets :
  - **Jeux** :
    - **Boutiques suivies** et **petites boutiques** (itch.io, IndieGala, autres boutiques, souvent DRM-Free) : les
      jeux d'une boutique décochée ne sont ni affichés ni notifiés ; ceux déjà récupérés restent dans l'historique ;
    - **Types de contenus** : Jeux PC (par défaut) et **DLC et objets** (nombreux, désactivé par défaut). Cocher un
      type ou une boutique n'annonce pas ses offres déjà en cours : elles s'affichent seulement sur l'accueil ;
    - **Mots exclus** : un jeu dont le titre contient un de ces mots (mot entier, sans tenir compte des majuscules ni
      des accents : « Demo » n'exclut pas « Demolition ») n'apparaît nulle part, sauf s'il est déjà récupéré ;
      suggestions proposées ;
  - **Alertes** (notifications : rappels, heures calmes, résumé, Prime Gaming, seuil de note, fréquence) :
    - **rappel avant la fin** (activé par défaut), 6, 24 (par défaut) ou 48 h avant ;
    - **heures calmes** (de … h à … h, heure du téléphone) : rien ne s'affiche pendant la plage, les nouveaux jeux
      sont annoncés à la fin ; un jeu qui se termine pendant la plage reçoit son rappel juste avant ;
    - **résumé quotidien** à l'heure choisie, au lieu d'une notification par jeu (les rappels restent à part) ;
    - **rappel mensuel Prime Gaming** (désactivé par défaut) : Prime Gaming n'a pas de liste publique, FreeDrop
      vous rappelle seulement d'aller voir ;
    - **Seulement les jeux notés au moins** 70, 80 ou 90 % d'avis positifs (aucun seuil par défaut) : les jeux sous
      le seuil restent affichés, sans notification ; un jeu sans note est notifié ;
    - **Vérification en arrière-plan** : toutes les 3, 6 (par défaut) ou 12 h. Android peut la retarder
      (batterie faible, pas de réseau) ;
  - **Sources** :
    - **Ma bibliothèque Steam** : votre identifiant Steam (nom du profil, SteamID64 ou lien) et une **clé Web API**
      Steam gratuite (lien « Obtenir une clé Steam »), puis **Vérifier**. Les jeux que vous possédez déjà ne sont plus
      affichés ni notifiés, sur toutes les boutiques. Le profil doit montrer ses jeux (Steam › Modifier le profil ›
      Confidentialité › Détails des jeux : Public). La bibliothèque est relue une fois par jour ; **Oublier** efface
      identifiant, clé et liste ;
    - **Sources** : l'état de chaque source (dernière réponse, panne) et la clé IsThereAnyDeal (voir plus bas) ;
  - **Appli** :
    - **Données** : **Exporter** écrit un fichier JSON daté (tous les jeux, leur état et vos réglages, **sans** vos clés
      Steam et IsThereAnyDeal) ; **Importer** le fusionne avec ce qui est déjà là (un jeu récupéré le reste) et
      remplace les réglages. De quoi changer de téléphone ou réinstaller sans perdre l'historique. La sauvegarde
      automatique d'Android (Google) garde aussi jeux et réglages, jamais les clés ;
    - **Outils** : **Vérifier maintenant**, **Envoyer une notification de test**, **Fiabilité des notifications** ;
    - **Application** : version installée et « Rechercher une mise à jour ».
- **Journal des vérifications** (Réglages › Appli › Fiabilité › « Voir le journal ») : les 50 dernières vérifications, avec
  leur heure, leur origine (ouverture, tirer vers le bas, arrière-plan, bouton), les sources en panne et le nombre de
  nouveaux jeux. **Si aucune ligne « En arrière-plan » n'apparaît pendant une nuit**, le téléphone bloque FreeDrop :
  refaites les réglages Xiaomi.

## Mises à jour

Une fois par jour, en arrière-plan, FreeDrop regarde la dernière Release du dépôt GitHub (ou tout de suite avec
Réglages › Appli › « Rechercher une mise à jour »). Si une version plus récente existe, une notification et
un bandeau en haut des Réglages la proposent : **Installer** télécharge l'APK et ouvre l'installeur d'Android.
La première fois, Android demande d'autoriser FreeDrop à installer des applis : acceptez, revenez, puis touchez à
nouveau « Installer ». Vos jeux et réglages sont conservés.

Avant d'ouvrir l'installeur, FreeDrop vérifie que le fichier est bien la version annoncée et qu'il est signé avec la
même clé que l'appli installée. Si ce n'est pas le cas (APK construit en local, par exemple), un message l'explique :
il faut alors désinstaller FreeDrop et installer l'APK de la dernière Release à la main. Seules les Releases
« dernière version » (publiées depuis `main`) sont proposées, jamais les pré-versions.

## Sources

Par ordre de priorité (quand un même jeu vient de plusieurs sources, la première l'emporte et les autres complètent
ce qui lui manque : date de fin, prix…) :
- **Epic Games Store** : l'API officielle de la boutique (jeux à 100 % de réduction, et jeux à venir) ;
- **Steam** : la recherche officielle des promotions à 100 % (jeux, et DLC si le type est coché) ;
- **[IsThereAnyDeal](https://isthereanydeal.com/)** : offres gratuites de toutes les boutiques, **seulement avec une
  clé d'API** personnelle et gratuite (isthereanydeal.com → votre compte → Apps), à saisir dans Réglages › Sources.
  Sans clé, la source est désactivée et le reste fonctionne ;
- **[GamerPower](https://www.gamerpower.com/)** : GOG, Amazon Prime Gaming, Ubisoft, itch.io, IndieGala… Les offres
  itch.io sont vérifiées sur leur page (une offre qui affiche un prix est écartée).

Une offre IsThereAnyDeal sans boutique est rangée d'après l'adresse de son lien (freebies.indiegala.com → IndieGala).
Un même jeu sur la même boutique n'est affiché qu'une fois. Si une source est en panne, les autres continuent de
fonctionner et ses jeux restent affichés.

## Développement

Avec Android Studio, ou en ligne de commande depuis `android/` :
```sh
./gradlew testDebugUnitTest assembleRelease
```

Le build **debug** s'installe à côté de l'appli publiée : paquet `fr.freedrop.app.debug`, nommé « FreeDrop dev »,
avec ses propres données et sans mise à jour automatique.

**Clés IsThereAnyDeal et Steam, signature en local** : copiez `.env.example` en `.env` (ignoré par git) et
remplissez-le ; chaque build local le lit (une variable d'environnement du même nom est prioritaire). En CI, les
clés sont toujours vides : elles n'entrent jamais dans une Release, chacun saisit les siennes dans les Réglages
(rangées à part, exclues de la sauvegarde Android et de l'export). Une clé dans un APK s'extrait : ne partagez pas
un APK construit en local avec vos clés.

Organisation du code (`app/src/main/java/fr/freedrop/app/`) :
- `data/source/` : téléchargement et lecture des sources (Epic, Steam, IsThereAnyDeal, GamerPower, vérification
  itch.io), dédoublonnage, boutiques (`Store`) et types (`Kind`) ;
- `data/db/`, `data/GameRepository.kt` : base Room des jeux et du journal (schémas versionnés dans `app/schemas/`) ;
- `data/source/SteamRatings.kt` : notes des joueurs Steam ;
- `data/library/` : lecture de la bibliothèque Steam et correspondance avec les offres ;
- `data/backup/` : export et import JSON ;
- `data/AppSettings.kt`, `data/Secrets.kt` : réglages, dates de vérification et état des sources ; clés à part
  (DataStore) ;
- `work/` : vérification (`GameChecker`), tâche en arrière-plan (`CheckWorker`), passages programmés (heures
  calmes, résumé : `NotifySchedule.kt`), notifications ;
- `update/` : recherche de la dernière Release, téléchargement et contrôle de l'APK ;
- `widget/` : widget d'écran d'accueil (Jetpack Glance) ;
- `ui/` : écrans Compose (accueil, historique, statistiques, réglages, fiabilité, journal, assistant).

Les tests unitaires (`app/src/test/`, JUnit et Robolectric) couvrent les parseurs avec des réponses d'exemple, le
dédoublonnage et la fusion des vérifications en base, le choix des jeux à notifier ou à rappeler, les migrations de
la base, le journal, la mise à jour intégrée, le widget, le classement de l'accueil et de l'historique, les
réglages, la bibliothèque Steam, les notes et mots exclus, les heures calmes et le résumé, les statistiques, et
l'export / import.
