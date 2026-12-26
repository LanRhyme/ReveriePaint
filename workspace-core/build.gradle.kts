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

    applyDefaultHierarchyTemplate()
    sourceSets {
        // Android supplies org.json at runtime. Desktop adds it only to the JVM target.
        val jvmSharedMain by creating {
            dependsOn(commonMain.get())
        }
        val androidMain by getting {
            dependsOn(jvmSharedMain)
        }
        val desktopMain by getting {
            dependsOn(jvmSharedMain)
            dependencies { implementation("org.json:json:20240303") }
        }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
