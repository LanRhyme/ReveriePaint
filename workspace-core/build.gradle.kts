plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
}

kotlin {
    jvmToolchain(17)
    android {
        namespace = "com.reverie.paint.workspace"
        compileSdk = 36
        minSdk = 23
        withHostTest {}
    }
    jvm("desktop")

    sourceSets {
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
