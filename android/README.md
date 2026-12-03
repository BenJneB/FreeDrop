# 📱 Appli Android « Jeux gratuits »

L'appli est construite par GitHub Actions (workflow **Appli Android**) et publiée dans les
**Releases** du dépôt : pas besoin d'Android Studio pour l'installer.

> État : jalon J1 (squelette). L'appli s'ouvre sur un écran vide ; la liste des jeux arrive aux jalons suivants.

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

Le workflow se lance tout seul à chaque modification du dossier `android/`. Pour le lancer à la main :
onglet **Actions › Appli Android › Run workflow**.

Il crée une Release `android-v0.1.N` contenant `jeux-gratuits-0.1.N.apk`
(marquée « pré-version » si elle ne vient pas de la branche `main`).
Sans les secrets, l'APK est seulement disponible dans les artefacts du passage, signé avec une clé de debug :
il s'installe, mais ne pourra pas être mis à jour par les versions signées.

## 4. Installer sur le téléphone

1. Sur le téléphone, ouvrez le dépôt sur github.com, puis **Releases**, et téléchargez le dernier `.apk`.
2. Ouvrez le fichier téléchargé. Android demande d'**autoriser l'installation d'applis inconnues**
   pour Chrome (ou le gestionnaire de fichiers) : acceptez, puis revenez en arrière et touchez **Installer**.
3. Sur Xiaomi, l'analyse de sécurité de MIUI / HyperOS peut s'afficher : touchez **Installer quand même**.

Pour mettre à jour : même chemin avec le nouvel APK, il s'installe par-dessus l'ancien.

## 5. Réglages Xiaomi

À venir (jalon J5) : l'appli guidera pour le démarrage automatique et l'économiseur de batterie.

## Développement

Avec Android Studio, ou en ligne de commande depuis `android/` :
```sh
./gradlew testDebugUnitTest assembleRelease
```
