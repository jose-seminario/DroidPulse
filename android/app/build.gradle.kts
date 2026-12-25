plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.droidpulse.mobile"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.droidpulse.mobile"
        minSdk = 24
        targetSdk = 35
        versionCode = 113
        versionName = "1.1.3"
    }

    buildTypes {
        release {
            // Pure Android framework UI (no AppCompat/Material bloat) keeps the APK ultralight
            // (~1 MB) WITHOUT aggressive R8 class/resource stripping that can crash OEM ROMs.
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        aidl = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

val syncBloatwareDb by tasks.registering(Copy::class) {
    from(rootProject.file("../src-tauri/resources/bloatware_db.json"))
    into(layout.projectDirectory.dir("src/main/assets"))
}

afterEvaluate {
    tasks.named("preBuild").configure {
        dependsOn(syncBloatwareDb)
    }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
}
