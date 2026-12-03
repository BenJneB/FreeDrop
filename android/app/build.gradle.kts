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
val buildNumber = env("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "fr.freedrop.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "fr.freedrop.app"
        minSdk = 26
        targetSdk = 37
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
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
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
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
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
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
    testImplementation(libs.junit)
}
