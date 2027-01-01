// SPDX-License-Identifier: GPL-3.0-or-later
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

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
            api("io.github.reverienook:revo-ui:0.1.2")
            implementation("dev.chrisbanes.haze:haze:1.7.2")
            api("org.jetbrains.compose.components:components-resources:1.11.1")
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        val desktopTest by getting {
            dependencies { implementation(compose.desktop.currentOs) }
        }
    }
}

// "cat" is an app language without CLDR plural rules. Generate ordinary string entries from the same
// localized <item quantity="other"> values, retaining Compose formatting and one translation source.
val catPlurals = tasks.register("prepareCatPlurals") {
    val xml = fileTree("src/commonMain") {
        include("composeResources/values-cat/*.xml", "painting-res/values-cat/*.xml")
    }
    val target = layout.buildDirectory.file("generated/catPlurals/values/cat_plurals.xml")
    inputs.files(xml).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(target)
    doLast {
        val parser = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder()
        val entries = sortedMapOf<String, String>()
        for (file in xml) {
            val groups = parser.parse(file).getElementsByTagName("plurals")
            for (index in 0 until groups.length) {
                val group = groups.item(index) as Element
                val name = group.getAttribute("name")
                val items = group.getElementsByTagName("item")
                val other = (0 until items.length).map { items.item(it) as Element }
                    .single { it.getAttribute("quantity") == "other" }
                val text = other.textContent.replace("&", "&amp;").replace("<", "&lt;")
                check(entries.put(name, text) == null) { "Duplicate cat plural $name" }
            }
        }
        val output = target.get().asFile
        output.parentFile.mkdirs()
        output.writeText(buildString {
            appendLine("<resources>")
            entries.forEach { (name, text) -> appendLine("""    <string name="cat_plural_$name">$text</string>""") }
            appendLine("</resources>")
        })
    }
}

// Keep the vectors available to Android-only pages through R.drawable, without two source copies.
val paintingResources = tasks.register<Sync>("preparePaintingResources") {
    from("src/commonMain/composeResources", "src/commonMain/painting-res")
    from(catPlurals) { into("values") }
    // Android also reads painting-res directly. Its Formatter consumes %% while Compose
    // replaces only the indexed argument. Normalize the suffix before substitution so
    // brush names or other user-supplied text containing %% remain intact.
    val percentSuffix = Regex("""(%[0-9]+\$[ds])%%""")
    filteringCharset = "UTF-8"
    filesMatching("values*/*.xml") {
        filter { line: String -> line.replace(percentSuffix, "$1%") }
    }
    into(layout.buildDirectory.dir("generated/paintingResources"))
    duplicatesStrategy = DuplicatesStrategy.FAIL
}

compose.resources {
    customDirectory("commonMain", layout.dir(paintingResources.map { it.destinationDir }))
    packageOfResClass = "com.reverie.paint.studio.resources"
    publicResClass = true
}
