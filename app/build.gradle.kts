plugins {
    id("com.android.application")
}

/** Verze aplikace: číslo sestavení a název, který se objeví i v názvu APK. */
val appVersionCode = 2
val appVersionName = "1.1"

// APK vznikne jako Gestures-<verze>-<typ>.apk
the<BasePluginExtension>().archivesName.set("Gestures-$appVersionName")

android {
    namespace = "cz.peki.gestures"
    compileSdk = 36

    defaultConfig {
        applicationId = "cz.peki.gestures"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
    }

    // Jeden sdílený ladicí klíč pro CoGo i GitHub, aby šly verze instalovat přes sebe.
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("signing/gestures-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    lint { checkReleaseBuilds = false }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
