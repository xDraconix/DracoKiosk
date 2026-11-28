plugins {
    id("com.android.application") version "9.0.1"
}
android {
    namespace = "de.kioskbrowser.tablet"
    compileSdk = 36

    defaultConfig {
        applicationId = "de.kioskbrowser.tablet"
        minSdk = 28
        targetSdk = 36
        versionCode = 4
        versionName = "0.4.0"
    }
}
