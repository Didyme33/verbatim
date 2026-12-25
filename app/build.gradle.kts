import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// Clé de publication, hors du dépôt : ~/.gradle/gradle.properties donne le chemin de son
// fichier de réglages (didyme.signing=…). Sans elle, la release ne se construit pas : mieux
// qu'un APK signé d'une autre clé, qu'Android refuserait d'installer par-dessus.
val releaseSigning = providers.gradleProperty("didyme.signing").orNull
    ?.let { path -> Properties().apply { file(path).inputStream().use { load(it) } } }

android {
    signingConfigs {
        create("release") {
            releaseSigning?.let { p ->
                storeFile = file(p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }

    namespace = "com.didyme.verbatim"
    compileSdk = 35
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "com.didyme.verbatim"
        minSdk = 29
        targetSdk = 35
        versionCode = 30
        versionName = "0.19.0"

        // arm64 pour le Pixel, x86_64 pour l'émulateur.
        // `-Ppixel` : arm64 seul, pour l'APK envoyé au téléphone.
        ndk {
            abiFilters += if (project.hasProperty("pixel")) listOf("arm64-v8a") else listOf("arm64-v8a", "x86_64")
        }
    }

    buildTypes {
        // Le debug s'installe à côté du release (et permet `run-as` pour inspecter les fichiers).
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Clé commune à Réserve, Verbatim, Glyphe et Touche : la permission « signature »
            // de Réserve ne s'accorde qu'aux applis signées comme elle.
            signingConfig = signingConfigs.getByName("release")
        }
    }

    // Deux variantes, même identifiant : on passe de l'une à l'autre en installant par-dessus.
    // - reserve : les modèles sont empruntés à Réserve ; pas de permission Réseau.
    // - autonome : Verbatim télécharge ses modèles elle-même (Hugging Face seulement), pour qui
    //   n'a que Verbatim. Si Réserve est installée, elle passe quand même par elle.
    flavorDimensions += "modeles"
    productFlavors {
        create("reserve") {
            dimension = "modeles"
            isDefault = true
            buildConfigField("boolean", "AUTONOMOUS", "false")
        }
        create("autonome") {
            dimension = "modeles"
            buildConfigField("boolean", "AUTONOMOUS", "true")
        }
    }

    // Couche ReserveFs (cpp/reserve_fs.c) : les moteurs lisent les modèles prêtés par Réserve.
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }


    // Le corpus est déjà compressé (Opus) ; le VAD est lu tel quel.
    androidResources {
        noCompress += listOf("ogg", "onnx")
    }

    // Bibliothèques natives compressées dans l'APK : onnxruntime pèse 22 Mo non compressé,
    // et l'APK doit tenir sous 30 Mo pour l'envoi.
    packaging {
        jniLibs.useLegacyPackaging = true
        dex.useLegacyPackaging = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}


// LiteRT 2.x tire les bibliothèques Google Play (livraison de modèles par le Play Store,
// AiPackModelProvider) : jamais utilisées ici, et elles ajoutaient des services au manifeste.
configurations.configureEach {
    exclude(group = "com.google.android.play")
    exclude(group = "com.google.android.gms")
}
dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)

    // LiteRT-LM (Google AI Edge, Apache 2.0) : résumés Gemma sur CPU ou GPU. Sans Play Services ni réseau.
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.20.1")
    // Le Tensor G6 : même version de LiteRT que celle de LiteRT-LM 0.20.1.
    implementation("com.google.ai.edge.litert:litert-npu-runtime-google-tensor:2.4.1")

    // sherpa-onnx (k2-fsa), AAR officiel de la release v1.13.8 : onnxruntime + JNI + API Kotlin.
    implementation(files("libs/sherpa-onnx-1.13.8.aar"))

    // Bibliothèque des enregistrements : segments horodatés + index plein texte (FTS4).
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    // org.json d'Android n'est qu'un bouchon sur la JVM : les tests lisent leurs fixtures avec le vrai.
    testImplementation(libs.org.json)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
