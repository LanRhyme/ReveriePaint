// SPDX-License-Identifier: GPL-3.0-or-later
import java.io.File
import java.util.Properties
import org.gradle.jvm.application.scripts.ScriptGenerator

plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
    application
}

// The published 0.1.3 API can reveal a scene but cannot resume an in-progress gathering.
// Compile against the extended API only when the explicitly included source build provides it.
val waveSources = providers.gradleProperty("revoUiPath").orNull?.let { path ->
    rootProject.file(path).resolve("revo-ui/src/commonMain/kotlin/top/reverienook/revo/ui")
}
val waveLaunch = waveSources?.resolve("RevoWaveLaunch.kt")?.isFile == true
val waveImmediate = waveLaunch && waveSources?.resolve("RevoWaveImmediate.kt")?.isFile == true
kotlin {
    jvmToolchain(17)
    if (waveLaunch) sourceSets.test { kotlin.srcDir("src/waveLaunchTest/kotlin") }
    sourceSets.main {
        kotlin.srcDir(if (waveLaunch) "src/waveLaunch/kotlin" else "src/waveLegacy/kotlin")
        if (waveLaunch) kotlin.srcDir(if (waveImmediate) "src/waveImmediate/kotlin" else "src/waveMinimum/kotlin")
    }
}
if (providers.gradleProperty("revoUiPath").isPresent) {
    logger.lifecycle("RevoUI source build: wave launch API = $waveLaunch, immediate creation = $waveImmediate")
}

application {
    applicationName = "ReveriePaint"
    mainClass.set("com.reverie.paint.desktop.MainKt")
    applicationDefaultJvmArgs = listOf("-Dfile.encoding=UTF-8")
}

val hostWindows = System.getProperty("os.name").startsWith("Windows")
val mingwHome = providers.gradleProperty("mingwHome").orNull
val crossWindows = !hostWindows && mingwHome != null
val windows = hostWindows || crossWindows
val target = if (windows) "windows-x64" else "linux-x64"

val kritaBuild = providers.gradleProperty("desktopKritaBuild").orNull?.let {
    require(!windows && it.isNotBlank()) { "desktopKritaBuild requires a Linux x64 Krita build directory" }
    rootProject.file(it).also { dir ->
        require(dir.resolve("bin/libkritaimage.so").isFile) { "Missing libkritaimage.so in $dir/bin" }
    }
}
val variant = if (kritaBuild == null) target else "$target-krita"

dependencies {
    implementation(project(":studio-ui"))
    implementation(project(":document-core"))
    implementation("org.jetbrains.compose.desktop:desktop-jvm-$target:1.11.1")
    implementation("org.jetbrains.compose.ui:ui-backhandler:1.11.1")
    implementation("org.jetbrains.compose.material3:material3:1.9.0")
    implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")
    implementation("org.json:json:20240303")
    implementation("org.jcodec:jcodec:0.2.5")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    testImplementation(kotlin("test-junit"))
    testImplementation("androidx.navigationevent:navigationevent:1.0.1")
}

// Only desktop builds need C and C++ compilers. The APK continues using the checked-in Android libraries.
val cpp = layout.projectDirectory.dir("src/main/cpp")
val nativeDir = layout.buildDirectory.dir("native/$variant")
val nativeOut = nativeDir.get().dir("out")
val libraryName = if (windows) "reverie_desktop.dll" else "libreverie_desktop.so"
val configureDesktopNative by tasks.registering(Exec::class) {
    inputs.files(cpp.file("CMakeLists.txt"), cpp.file("KritaRuntime.cmake"))
    if (kritaBuild != null) inputs.file(kritaBuild.resolve("CMakeCache.txt"))
    outputs.file(nativeDir.map { it.file("build.ninja") })
    commandLine(
        "cmake", "-S", cpp.asFile, "-B", nativeDir.get().asFile, "-G", "Ninja",
        "-DCMAKE_BUILD_TYPE=Release", "-DJAVA_HOME=${System.getProperty("java.home")}",
        "-DCMAKE_LIBRARY_OUTPUT_DIRECTORY=${nativeOut.asFile}",
        "-DCMAKE_RUNTIME_OUTPUT_DIRECTORY=${nativeOut.asFile}",
    )
    if (kritaBuild != null) args("-DKRITA_BUILD=$kritaBuild")
    if (crossWindows) {
        val tool = file("$mingwHome/bin/x86_64-w64-mingw32").absolutePath
        args(
            "-DCMAKE_SYSTEM_NAME=Windows", "-DCMAKE_C_COMPILER=$tool-clang",
            "-DCMAKE_CXX_COMPILER=$tool-clang++", "-DCMAKE_RC_COMPILER=$tool-windres",
        )
    }
}
val buildDesktopNative by tasks.registering(Exec::class) {
    dependsOn(configureDesktopNative)
    inputs.dir(cpp)
    inputs.dir(rootProject.file("third_party/libwebp-src"))
    if (kritaBuild != null) {
        inputs.files(fileTree(kritaBuild.resolve("bin")) { include("libkrita*.so.*.*.*", "krita*.so") })
        inputs.files(rootProject.fileTree("app/src/main/cpp") { include("ReverieCoreFilterKernels.*") })
        inputs.file(rootProject.file("app/src/main/cpp/ReverieBrushResourcePool.cpp"))
        inputs.file(rootProject.file("app/src/main/cpp/ReverieMaskingBrushRenderer.cpp"))
        val cache = providers.fileContents(layout.file(provider { kritaBuild.resolve("CMakeCache.txt") })).asText
        val strokes = cache.map { text ->
            val home = text.lineSequence().first { it.startsWith("CMAKE_HOME_DIRECTORY:INTERNAL=") }
            File(home.substringAfter('=')).resolve("libs/ui/tool/strokes")
        }
        inputs.files(strokes.map { dir -> dir.listFiles { file -> file.name.startsWith("KisMaskingBrush") } })
        inputs.files(fileTree(kritaBuild.resolve("libs")) { include("**/*_export.h") })
    }
    if (windows) {
        inputs.files("src/main/launcher/Windows.cpp", "src/main/launcher/Windows.rc")
        inputs.file(rootProject.file("art/ReveriePaint.ico"))
        outputs.file(nativeOut.file("ReveriePaint.exe"))
    }
    inputs.files(rootProject.fileTree("app/src/main/cpp") { include("*.h") })
    inputs.file(rootProject.file("app/src/main/cpp/ReverieCoreMixingPalette.cpp"))
    outputs.file(nativeOut.file(libraryName))
    commandLine("cmake", "--build", nativeDir.get().asFile, "--clean-first", "--parallel", "2")
}

val kritaAssets = rootProject.file("app/src/main/assets")
val kritaResources = rootProject.fileTree(kritaAssets) {
    include("paintoppresets/*.kpp", "paintoppresets/*.myb", "paintoppresets/*_prev.png", "brushes/*", "patterns/*")
}

// Convert once at build time, with the same KPP reader used for imports. No JNI or target OS code.
val portableBrushPack = layout.buildDirectory.file("generated/brushes/portable.zip")
val portableBrushIndex = tasks.register<JavaExec>("portableBrushIndex") {
    classpath(sourceSets.main.get().output.classesDirs, configurations.runtimeClasspath)
    mainClass.set("com.reverie.paint.desktop.DesktopBundledStampCompiler")
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(17)) })
    jvmArgs("-Djava.awt.headless=true", "-Dfile.encoding=UTF-8")
    maxHeapSize = "384m"
    inputs.files(kritaResources).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(portableBrushPack)
    args(kritaAssets.absolutePath, portableBrushPack.get().asFile.absolutePath)
}

val stageKritaRuntime = kritaBuild?.let { build ->
    tasks.register<Exec>("stageKritaRuntime") {
        dependsOn(buildDesktopNative)
        val script = rootProject.file("scripts/package_desktop_krita.py")
        val libs = build.resolve("bin")
        val destination = nativeDir.get().dir("runtime")
        inputs.files(script, nativeOut.file(libraryName))
        inputs.files(fileTree(libs) { include("libkrita*.so.*.*.*", "krita*.so") })
        inputs.files(kritaResources)
        outputs.dir(destination)
        commandLine("python3", script, nativeOut.file(libraryName).asFile, libs, destination.asFile, kritaAssets)
    }
}

// The plugin API checks the same release version on both hosts, including development builds.
val hostVersion = providers.fileContents(rootProject.layout.projectDirectory.file("app/build.gradle.kts"))
    .asText.map { script ->
        script.lineSequence().single { it.trimStart().startsWith("versionName = ") }
            .substringAfter('"').substringBefore('"')
    }

tasks.processResources {
    val releaseName = hostVersion.get()
    inputs.property("hostVersion", releaseName)
    val newsEnabled = providers.gradleProperty("newsFeed").orNull?.toBoolean() != false
    inputs.property("newsEnabled", newsEnabled)
    filesMatching("reverie-version.properties") {
        expand("hostVersion" to releaseName, "newsEnabled" to newsEnabled.toString())
    }
    from(rootProject.layout.projectDirectory) { include("CHANGELOG.md", "CHANGELOG_ZH.md") }
    from(rootProject.file("app/src/main/assets")) { include("fonts/LXGWWenKaiLite-Regular.ttf") }
    from(kritaAssets) { include("i18n/brush_names/*.json") }
    if (stageKritaRuntime != null) {
        from(stageKritaRuntime) { into("krita") }
        from(kritaResources) { into("krita") }
    } else {
        dependsOn(portableBrushIndex)
        from(zipTree(portableBrushPack)) { into("krita") }
    }
    dependsOn(buildDesktopNative)
    from(nativeOut.file(libraryName))
    from(rootProject.file("art/icon.png"))
}
tasks.startScripts {
    val batch = layout.projectDirectory.file("src/main/launcher/ReveriePaint.bat").asFile
    inputs.file(batch)
    windowsStartScriptGenerator = ScriptGenerator { _, writer ->
        writer.write(batch.readLines().joinToString("\r\n", postfix = "\r\n"))
    }
}
distributions.main {
    contents {
        if (kritaBuild != null) from(rootProject.file("docs/architecture/DESKTOP.md"))
        from(rootProject.files("LICENSE", "LICENSE-PLUGIN-EXCEPTION"))
        from("licenses") { into("licenses") }
        from(rootProject.file("third_party/libwebp-src")) {
            include("COPYING", "PATENTS", "AUTHORS")
            into("licenses/libwebp")
        }
    }
}
tasks.distZip { archiveClassifier.set(variant) }
tasks.distTar { archiveClassifier.set(variant) }

// Supply an unpacked runtime explicitly. Ordinary builds never download or redistribute a JRE.
val expectedOs = if (windows) "Windows" else "Linux"
val expectedJava = if (windows) "bin/javaw.exe" else "bin/java"
val runtimeRoot = providers.gradleProperty("desktopRuntime").orElse("").map { path ->
    require(path.isNotEmpty()) { "Use -PdesktopRuntime=/path/to/an/unpacked/$expectedOs-x64-jre" }
    val home = File(path)
    require(home.isAbsolute && home.resolve(expectedJava).isFile && home.resolve("release").isFile) {
        "Expected an absolute path to an unpacked $expectedOs JRE, including $expectedJava and release"
    }
    val metadata = Properties()
    home.resolve("release").inputStream().use(metadata::load)
    fun property(key: String) = metadata.getProperty(key).orEmpty().trim('"')
    require(property("OS_NAME") == expectedOs && property("OS_ARCH") in setOf("amd64", "x86_64")) {
        "JRE does not match $expectedOs x64"
    }
    require((property("JAVA_VERSION").substringBefore('.').toIntOrNull() ?: 0) >= 17) { "Requires Java 17+" }
    home
}

tasks.register<Zip>("portableZip") {
    group = "distribution"
    description = "Bundle the desktop app with a matching JRE provided via -PdesktopRuntime"
    dependsOn(buildDesktopNative)
    archiveBaseName.set("ReveriePaint")
    archiveClassifier.set("$variant-portable")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    into("ReveriePaint") {
        from(rootProject.files("LICENSE", "LICENSE-PLUGIN-EXCEPTION"))
        from("licenses") { into("licenses") }
        from(rootProject.file("third_party/libwebp-src")) {
            include("COPYING", "PATENTS", "AUTHORS")
            into("licenses/libwebp")
        }
        into("lib") {
            from(tasks.jar)
            from(configurations.runtimeClasspath)
        }
        into("runtime") {
            from(runtimeRoot)
            if (!windows) {
                filesMatching(listOf("bin/*", "lib/jspawnhelper", "lib/jexec")) {
                    permissions { unix("755") }
                }
            }
        }
        if (windows) from(nativeOut.file("ReveriePaint.exe")) else {
            from(rootProject.file("art/icon.png"))
            from("src/main/launcher") {
                include("ReveriePaint", "install-menu")
                filePermissions { unix("755") }
            }
        }
    }
}

// Compile the same Java client used on both release runners. Kotlin defaults cannot hide ABI changes here.
tasks.named<JavaCompile>("compileTestJava") {
    source(rootProject.file("scripts/DesktopPreviewSmoke.java"))
}

tasks.test {
    systemProperty("reverie.test.krita", (kritaBuild != null).toString())
}
