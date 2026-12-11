plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

// Valeurs locales : variable d'environnement, sinon ligne `NOM=valeur` du fichier android/.env (ignoré par git,
// modèle dans android/.env.example). Le fichier est relu à chaque build.
val dotEnv: Map<String, String> = providers.fileContents(rootProject.layout.projectDirectory.file(".env")).asText.orNull
    ?.lineSequence()
    ?.map(String::trim)
    ?.filter { it.isNotEmpty() && !it.startsWith("#") && '=' in it }
    ?.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim().removeSurrounding("\"") }
    .orEmpty()
fun env(name: String): String? =
    (providers.environmentVariable(name).orNull ?: dotEnv[name])?.takeIf { it.isNotBlank() }

// Signature stable des APK distribués : fournie par GitHub Actions (secrets du dépôt, voir android/README.md)
// ou, en local, par des variables du même nom (environnement ou .env). Sans elle, l'APK release est signé avec la
// clé de debug : il s'installe, mais ne pourra pas être mis à jour par un APK signé avec la vraie clé.
// Chemin relatif : lu depuis android/app/.
val keystorePath = env("ANDROID_KEYSTORE_FILE")
val keystore = keystorePath?.let { file(it) }?.takeIf { it.isFile }
val storePass = env("ANDROID_KEYSTORE_PASSWORD")
val alias = env("ANDROID_KEY_ALIAS")
val keyPass = env("ANDROID_KEY_PASSWORD")
// Les quatre valeurs ou rien : une clé sans mot de passe ferait échouer assembleRelease.
val signingComplete = keystore != null && storePass != null && alias != null && keyPass != null
when {
    keystorePath != null && keystore == null ->
        logger.warn("Keystore introuvable (${file(keystorePath)}) : APK release signé avec la clé de debug.")
    keystorePath == null && (storePass != null || alias != null || keyPass != null) ->
        logger.warn("ANDROID_KEYSTORE_FILE manquant : APK release signé avec la clé de debug.")
    keystore != null && !signingComplete ->
        logger.warn("Signature incomplète (mot de passe ou alias manquant) : APK release signé avec la clé de debug.")
}

// Numéro de version : numéro du passage GitHub Actions, pour que chaque APK s'installe par-dessus le précédent.
// Même calcul dans .github/workflows/android.yml (VERSION_CODE / VERSION_NAME).
val buildNumber = env("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

// Dépôt GitHub (« propriétaire/dépôt ») : URL du User-Agent et source des mises à jour intégrées.
// Fourni par GitHub Actions ; en local, le dépôt public de l'appli.
val githubRepository = env("GITHUB_REPOSITORY") ?: "BenJneB/FreeDrop"

// Clé IsThereAnyDeal (PLAN-V2.md, annexe C) : builds locaux seulement, jamais dans les APK de la CI (les Releases
// sont publiques et une clé s'extrait d'un APK). Une clé saisie dans Réglages › Sources la remplace.
val itadApiKey = if (env("CI") == "true") "" else env("ITAD_API_KEY").orEmpty()

// Clé Web API Steam (W1, bibliothèque) : même règle que la clé IsThereAnyDeal, saisie dans Réglages › Ma bibliothèque.
val steamApiKey = if (env("CI") == "true") "" else env("STEAM_API_KEY").orEmpty()

fun quoted(value: String) = "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""

android {
    namespace = "fr.freedrop.app"
    // API 37.1 : exigée par Compose 1.13 (compose-bom 2026.12.00) ; targetSdk reste 37.
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "fr.freedrop.app"
        minSdk = 26
        targetSdk = 37
        versionCode = buildNumber
        versionName = "0.2.$buildNumber"
        buildConfigField("String", "GITHUB_REPOSITORY", "\"$githubRepository\"")
        buildConfigField("String", "ITAD_API_KEY", quoted(itadApiKey))
        buildConfigField("String", "STEAM_API_KEY", quoted(steamApiKey))
    }

    signingConfigs {
        if (signingComplete) {
            create("release") {
                storeFile = keystore
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        // APK de développement (installé par USB) : autre paquet, nommé « FreeDrop dev » (src/debug/res), pour
        // cohabiter avec l'APK release signé par la CI au lieu d'exiger une désinstallation à chaque changement.
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-dev"
            // Mise à jour intégrée (V3) réservée au paquet release : l'APK de dev ne cherche ni n'installe rien.
            buildConfigField("boolean", "UPDATES_ENABLED", "false")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            buildConfigField("boolean", "UPDATES_ENABLED", "true")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Tests Robolectric (vraie base SQLite sur la JVM) : ils ont besoin des ressources de l'appli.
    testOptions.unitTests.isIncludeAndroidResources = true

    // Android Lint (./gradlew lintDebug, job « Lint » de la CI) : le moindre avertissement fait échouer.
    lint {
        warningsAsErrors = true
        abortOnError = true
        // Versions des dépendances : Dependabot (.github/dependabot.yml) propose les mises à jour chaque semaine.
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable")
    }
}

// En CI, un avertissement du compilateur Kotlin fait échouer le build (en local, il reste un avertissement).
kotlin {
    compilerOptions {
        allWarningsAsErrors = env("CI") == "true"
    }
}

// Schémas de la base versionnés dans le dépôt, pour écrire les migrations des prochains jalons.
room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.androidx.browser)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.work.runtime)
    implementation(libs.datastore.preferences)
    implementation(libs.glance.appwidget)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.glance.appwidget.testing)
}
