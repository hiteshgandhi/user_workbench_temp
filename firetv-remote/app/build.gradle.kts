plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.hitesh.firetvremote"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.hitesh.firetvremote"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources {
            excludes += setOf("META-INF/*.kotlin_module", "META-INF/versions/**")
        }
    }
}

dependencies {
    implementation("dev.mobile:dadb:1.2.10")
}
