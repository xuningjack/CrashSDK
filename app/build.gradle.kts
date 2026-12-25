plugins {
    id("com.android.application")
}

android {
    namespace = "com.jack.crashdemo"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.jack.crashdemo"
        minSdk = 24
        targetSdk = 36
        versionCode = 20000
        versionName = "2.0.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":crashsdk"))
}
