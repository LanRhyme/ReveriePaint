// SPDX-License-Identifier: GPL-3.0-or-later
plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.compose") version "1.11.1"
    kotlin("plugin.compose")
}

kotlin {
    jvmToolchain(17)
    android {
        namespace = "com.reverie.paint.studio"
        compileSdk = 36
        minSdk = 23
        androidResources.enable = true
        withHostTest {}
    }
    jvm("desktop")

    applyDefaultHierarchyTemplate()
    sourceSets {
        val jvmSharedMain by creating { dependsOn(commonMain.get()) }
        val androidMain by getting { dependsOn(jvmSharedMain) }
        val desktopMain by getting { dependsOn(jvmSharedMain) }

        commonMain.dependencies {
            api(project(":workspace-core"))
            api(project(":document-core"))
            implementation("org.jetbrains.compose.runtime:runtime:1.11.1")
            implementation("org.jetbrains.compose.ui:ui:1.11.1")
            implementation("org.jetbrains.compose.foundation:foundation:1.11.1")
            implementation("org.jetbrains.compose.material3:material3:1.9.0")
            implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")
            api("io.github.reverienook:revo-ui:0.1.1")
            api("org.jetbrains.compose.components:components-resources:1.11.1")
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        val desktopTest by getting {
            dependencies { implementation(compose.desktop.currentOs) }
        }
    }
}

// Keep the vectors available to Android-only pages through R.drawable, without two source copies.
val paintingResources = tasks.register<Sync>("preparePaintingResources") {
    from("src/commonMain/composeResources", "src/commonMain/painting-res")
    into(layout.buildDirectory.dir("generated/paintingResources"))
    duplicatesStrategy = DuplicatesStrategy.FAIL
}

compose.resources {
    customDirectory("commonMain", layout.dir(paintingResources.map { it.destinationDir }))
    packageOfResClass = "com.reverie.paint.studio.resources"
    publicResClass = true
}
