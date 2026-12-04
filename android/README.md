# 📱 FreeDrop — appli Android

L'appli est construite par GitHub Actions (workflow **FreeDrop Android**) et publiée dans les
**Releases** du dépôt : pas besoin d'Android Studio pour l'installer.

FreeDrop vérifie plusieurs fois par jour les jeux PC offerts (Epic Games Store, Steam, GOG, Amazon Prime Gaming,
Ubisoft), envoie une notification pour chaque nouveau jeu et ouvre sa page dans Chrome pour le récupérer en un clic.
Elle ne se connecte jamais à vos comptes et ne récupère rien toute seule.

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

Le workflow se lance tout seul sur chaque **pull request** qui modifie le dossier `android/` : il lance les tests
et dépose l'APK dans les **artefacts** du passage (fichier zip, visible une fois connecté à GitHub).

Chaque **fusion sur `main`** qui modifie `android/` publie une Release `android-v0.2.N` contenant
`freedrop-0.2.N.apk`, marquée « dernière version ». Son texte donne le `versionCode` (lu par la mise à jour
intégrée) et les titres des commits depuis la Release précédente.

Pour publier une version de test depuis une autre branche : onglet **Actions › FreeDrop Android › Run workflow**,
en choisissant la branche ; la Release est alors marquée « pré-version » (et « dernière version » si c'est `main`).
Sans les secrets, l'APK est seulement disponible dans les artefacts du passage, signé avec une clé de debug :
il s'installe, mais ne pourra pas être mis à jour par les versions signées.

## 4. Installer sur le téléphone

1. Sur le téléphone, ouvrez le dépôt sur github.com, puis **Releases**, et téléchargez le dernier `.apk`.
2. Ouvrez le fichier téléchargé. Android demande d'**autoriser l'installation d'applis inconnues**
   pour Chrome (ou le gestionnaire de fichiers) : acceptez, puis revenez en arrière et touchez **Installer**.
3. Sur Xiaomi, l'analyse de sécurité de MIUI / HyperOS peut s'afficher : touchez **Installer quand même**.

Pour mettre à jour : même chemin avec le nouvel APK, il s'installe par-dessus l'ancien.

## 5. Premier lancement et réglages Xiaomi

Au premier lancement, un assistant en trois étapes :
1. **Notifications** : touchez « Autoriser les notifications » (Android 13 et plus).
2. **Arrière-plan** : sur Xiaomi (MIUI / HyperOS), le système arrête les applis en arrière-plan ; sans ces réglages,
   aucune vérification n'a lieu et aucune notification n'arrive :
   - **Démarrage automatique** : activez FreeDrop dans la liste ;
   - **Batterie** : choisissez « Pas de restriction » (« Aucune restriction » sur les anciens MIUI) ;
   - facultatif : dans les applis récentes, appui long sur FreeDrop → cadenas.
3. **Comptes** : connectez-vous une fois dans **Chrome** à Epic Games, GOG, Steam, Amazon et Ubisoft.

Ces réglages restent accessibles dans **⋮ › Réglages › Fiabilité des notifications**. Cet écran affiche aussi la date
de la dernière vérification réussie, et celle de la dernière faite en arrière-plan : si cette dernière date de plus
d'une journée, le téléphone bloque FreeDrop, refaites les réglages.

## 6. Utilisation

- **Accueil « En cours »** : les jeux gratuits du moment, du plus urgent au moins urgent, puis les jeux Epic
  **à venir**. Tirez vers le bas pour vérifier à nouveau (l'appli vérifie aussi à chaque ouverture).
  - **Récupérer** ouvre la page du jeu dans Chrome ;
  - **Déjà récupéré** et **Ignorer** retirent le jeu de la liste (avec « Annuler » juste après).
- **Notifications** : une par nouveau jeu (jamais deux fois pour le même ; pas pour les jeux déjà en cours
  au tout premier lancement, puisqu'ils s'affichent dans l'appli) ; la toucher ouvre la page du jeu,
  l'action « Déjà récupéré » le marque sans ouvrir l'appli. Un **rappel** arrive 24 h avant la fin d'un jeu
  pas encore récupéré. Les deux types ont leur propre catégorie dans les réglages de notifications d'Android.
- **⋮ › Historique** : jeux récupérés (« Annuler » pour les remettre dans la liste), ignorés encore en cours
  (« Rétablir »), et terminés sans avoir été récupérés. Les jeux terminés sont oubliés après 180 jours.
- **⋮ › Réglages** :
  - **Boutiques suivies** : les jeux d'une boutique décochée ne sont ni affichés (accueil, historique) ni notifiés,
    même quand on la recoche plus tard ;
  - **Vérification en arrière-plan** : toutes les 3, 6 (par défaut) ou 12 h. Android peut la retarder
    (batterie faible, pas de réseau) ;
  - **Rappel** 24 h avant la fin : activé par défaut ;
  - **Vérifier maintenant**, **Envoyer une notification de test** et **Fiabilité des notifications**.

## Sources

- **Epic Games Store** : l'API officielle de la boutique (jeux à 100 % de réduction, et jeux à venir) ;
- **Steam, GOG, Amazon Prime Gaming, Ubisoft** : l'API publique de [GamerPower](https://www.gamerpower.com/).

Les jeux en double (même titre) ne sont affichés qu'une fois. Si une source est en panne, l'autre continue de
fonctionner et ses jeux restent affichés.

## Développement

Avec Android Studio, ou en ligne de commande depuis `android/` :
```sh
./gradlew testDebugUnitTest assembleRelease
```

Organisation du code (`app/src/main/java/fr/freedrop/app/`) :
- `data/source/` : téléchargement et lecture des sources Epic et GamerPower ;
- `data/db/`, `data/GameRepository.kt` : base Room des jeux (schémas versionnés dans `app/schemas/`) ;
- `data/AppSettings.kt` : réglages et dates de vérification (DataStore) ;
- `work/` : vérification (`GameChecker`), tâche en arrière-plan (`CheckWorker`), notifications ;
- `ui/` : écrans Compose (accueil, historique, réglages, fiabilité, assistant).

Les tests unitaires (`app/src/test/`) couvrent les parseurs avec des réponses JSON d'exemple, la fusion des
vérifications en base, le choix des jeux à notifier ou à rappeler, le classement de l'accueil et de l'historique,
et les réglages.
