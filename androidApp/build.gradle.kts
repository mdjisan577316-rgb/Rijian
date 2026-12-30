plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "cn.rijian.daily"
    compileSdk = 36
    defaultConfig {
        applicationId = "cn.rijian.daily"
        minSdk = 26
        targetSdk = 36
        versionCode = 10
        versionName = "1.7.1"
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}
dependencies {
    implementation(project(":shared"))
    implementation("androidx.activity:activity-compose:1.11.0")
}
