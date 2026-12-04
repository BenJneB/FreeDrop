plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

// Signature stable des APK distribués : fournie par GitHub Actions (secrets du dépôt, voir android/README.md)
// ou, en local, par des variables d'environnement du même nom. Sans elle, l'APK release est signé avec la clé
// de debug : il s'installe, mais ne pourra pas être mis à jour par un APK signé avec la vraie clé.
fun env(name: String): String? = providers.environmentVariable(name).orNull?.takeIf { it.isNotBlank() }
val keystore = env("ANDROID_KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.isFile }
val storePass = env("ANDROID_KEYSTORE_PASSWORD")
val alias = env("ANDROID_KEY_ALIAS")
val keyPass = env("ANDROID_KEY_PASSWORD")
// Les quatre valeurs ou rien : une clé sans mot de passe ferait échouer assembleRelease.
val signingComplete = keystore != null && storePass != null && alias != null && keyPass != null
if (keystore != null && !signingComplete) {
    logger.warn("Signature incomplète (mot de passe ou alias manquant) : APK release signé avec la clé de debug.")
}

// Numéro de version : numéro du passage GitHub Actions, pour que chaque APK s'installe par-dessus le précédent.
// Même calcul dans .github/workflows/android.yml (VERSION_CODE / VERSION_NAME).
val buildNumber = env("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

// Dépôt GitHub (« propriétaire/dépôt ») : URL du User-Agent et source des mises à jour intégrées.
// Fourni par GitHub Actions ; en local, le dépôt public de l'appli.
val githubRepository = env("GITHUB_REPOSITORY") ?: "BenJneB/FreeDrop"

android {
    namespace = "fr.freedrop.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "fr.freedrop.app"
        minSdk = 26
        targetSdk = 37
        versionCode = buildNumber
        versionName = "0.2.$buildNumber"
        buildConfigField("String", "GITHUB_REPOSITORY", "\"$githubRepository\"")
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
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
