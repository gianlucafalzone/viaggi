import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// numero di versione: il numero del giro di GitHub (sempre crescente: Android installa sopra solo versioni più nuove)
val build = (System.getenv("VERSION_CODE") ?: "1").toInt()
// la chiave di firma dei soli Viaggi (segreti ANDROID_KEYSTORE e ANDROID_KEYSTORE_PASSWORD su GitHub).
// Senza: firma di prova, solo per provare
val keystore = System.getenv("KEYSTORE_FILE")

android {
    namespace = "app.viaggi"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.viaggi"
        minSdk = 26
        targetSdk = 35
        versionCode = build
        versionName = "1.$build"
        // solo i processori dei telefoni: la mappa (MapLibre) porta 13 MB per ogni tipo di processore
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        create("release") {
            if (keystore != null) {
                storeFile = file(keystore)
                storeType = "pkcs12"
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = "viaggi"
                keyPassword = System.getenv("KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (keystore != null) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // i file della mappa (font .pbf) restano come sono, senza compressione
    androidResources {
        noCompress += listOf("pbf")
    }
    lint {
        // l'app si installa a mano, non dal Play Store
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // FileProvider (l'aggiornamento da passare all'installatore)
    implementation("androidx.core:core:1.13.1")
    // ComponentActivity: la fotocamera del QR segue la vita della schermata
    implementation("androidx.activity:activity:1.9.3")
    // la mappa senza rete: MapLibre legge il file .pmtiles scaricato
    implementation("org.maplibre.gl:android-sdk:13.8.0")
    // il QR per passare il viaggio agli altri telefoni: disegnarlo e leggerlo, senza rete
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")

    testImplementation("junit:junit:4.13.2")
    // nei test android.jar ha solo gli stub (org.json lancia «Stub!»): la libreria vera
    testImplementation("org.json:json:20240303")
}
