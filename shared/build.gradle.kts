plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
    id("com.google.devtools.ksp")
}

val roomVersion = "2.8.4"
val ktorVersion = "3.3.3"
compose.resources {
    packageOfResClass = "cn.rijian.daily.resources"
}
kotlin {
    android {
        androidResources.enable = true
        namespace = "cn.rijian.shared"
        compileSdk = 36
        minSdk = 26
    }
    jvm()
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }
    sourceSets {
        commonMain.dependencies {
            implementation("org.jetbrains.compose.components:components-resources:1.11.1")
            implementation("org.jetbrains.compose.foundation:foundation:1.11.1")
            api("org.jetbrains.compose.material3:material3:1.9.0")
            implementation("org.jetbrains.compose.ui:ui:1.11.1")
            implementation("org.jetbrains.compose.ui:ui-backhandler:1.11.1")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.7.1")
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.10.0")
            implementation("com.squareup.okio:okio:3.16.0")
            implementation("io.ktor:ktor-client-core:$ktorVersion")
            implementation("androidx.room:room-runtime:$roomVersion")
            implementation("androidx.sqlite:sqlite-bundled:2.6.2")
        }
        androidMain.dependencies { implementation("io.ktor:ktor-client-okhttp:$ktorVersion") }
        iosMain.dependencies { implementation("io.ktor:ktor-client-darwin:$ktorVersion") }
        jvmMain.dependencies { implementation("io.ktor:ktor-client-okhttp:$ktorVersion") }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
            implementation("io.ktor:ktor-client-mock:$ktorVersion")
        }
    }
}

dependencies {
    listOf("Android", "Jvm", "IosArm64", "IosSimulatorArm64").forEach {
        add("ksp$it", "androidx.room:room-compiler:$roomVersion")
    }
}
