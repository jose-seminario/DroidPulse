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
        versionCode = 110
        versionName = "1.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with standard debug key so followers can install directly without Play Protect keystore errors.
            // Replace with your own release keystore via GitHub Secrets when publishing to stores.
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
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
