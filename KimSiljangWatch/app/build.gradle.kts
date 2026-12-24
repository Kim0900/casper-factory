plugins {
    id("com.android.application")
}

// Q-1222-C76: no signing material in this project. CI builds an unsigned release APK only.
// Signing/installation happen only after face-to-face MAGI review and operating approval.
android {
    namespace = "kr.magi.kimsiljangwatch"
    compileSdk = 36

    defaultConfig {
        applicationId = "kr.magi.kimsiljangwatch"
        minSdk = 31 // A31 (SM-A315N) runs Android 12 = API 31
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            isDebuggable = false
            signingConfig = null
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
