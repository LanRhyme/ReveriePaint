// SPDX-License-Identifier: GPL-3.0-or-later
plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
}

kotlin {
    jvmToolchain(17)
    android {
        namespace = "com.reverie.paint.document"
        compileSdk = 36
        minSdk = 23
        withHostTest {}
    }
    jvm("desktop")

    applyDefaultHierarchyTemplate()
    sourceSets {
        val jvmSharedMain by creating {
            dependsOn(commonMain.get())
            dependencies { implementation("com.squareup.okhttp3:okhttp:4.12.0") }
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
