import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// AGP 9.x has built-in Kotlin support - no org.jetbrains.kotlin.android plugin needed

// 预编译 jni 模式(默认): 使用 third_party/android-native-libs 里预编译的
// libreverie_jni.so + 全部 Krita/Qt/KF6 动态库, 无需本地 Qt/Krita 环境,
// 克隆即可构建 APK
// 强制重新编译 C++: ./gradlew assembleDebug -PbuildNative
//   (需要本地 Qt for Android 6.6.3 + Krita 源码 + KF6 头文件, 见 README)
val prebuiltJni = rootProject.file("third_party/android-native-libs/libreverie_jni.so").isFile
val buildNative = project.hasProperty("buildNative")
val usePrebuiltJni = prebuiltJni && !buildNative

// 前缓冲低延迟组件的唯一版本出处: 依赖与 BuildConfig.GRAPHICS_CORE_VERSION 共用,
// 便于在日志/崩溃报告里确认测试包到底带的哪个版本 (1.0.4 → 1.1.0-beta01 修复了拆解竞态崩溃)
val graphicsCoreVersion = "1.1.0-beta01"

val localProps = Properties()
val localPropsFile = rootProject.file("local.properties")
if (localPropsFile.isFile) {
    localProps.load(localPropsFile.inputStream())
}
val aifadianApiToken = (project.findProperty("AIFADIAN_API_TOKEN") as? String)
    ?: System.getenv("AIFADIAN_API_TOKEN")
    ?: localProps.getProperty("AIFADIAN_API_TOKEN", "")

val aifadianUserId = (project.findProperty("AIFADIAN_USER_ID") as? String)
    ?: System.getenv("AIFADIAN_USER_ID")
    ?: localProps.getProperty("AIFADIAN_USER_ID", "")

// 崩溃遥测端点与上报 key (见 docs/architecture/TELEMETRY.md)
// 留空 = 这一份构建完全不上报遥测(纯净构建 / 第三方再分发 / 自建渠道)。
// 取值顺序: gradle property -> 环境变量 -> local.properties
// 显式关闭: ./gradlew assembleRelease -Ptelemetry=false
val telemetryOff = (project.findProperty("telemetry") as? String)?.toBoolean() == false
val telemetryEndpoint = if (telemetryOff) {
    ""
} else {
    (project.findProperty("telemetryEndpoint") as? String)
        ?: System.getenv("TELEMETRY_ENDPOINT")
        ?: localProps.getProperty("TELEMETRY_ENDPOINT", "")
}

val telemetryKey = if (telemetryOff) {
    ""
} else {
    (project.findProperty("telemetryKey") as? String)
        ?: System.getenv("TELEMETRY_KEY")
        ?: localProps.getProperty("TELEMETRY_KEY", "")
}

val newsFeedOff = (project.findProperty("newsFeed") as? String)?.toBoolean() == false
val newsFeedUrl = if (newsFeedOff) {
    ""
} else {
    (project.findProperty("newsFeedUrl") as? String)
        ?: System.getenv("NEWS_FEED_URL")
        ?: localProps.getProperty("NEWS_FEED_URL", "https://revp-news.lanrhyme.top/feed.json")
}

abstract class SyncChangelogAssetsTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val enChangelog: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val zhChangelog: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun sync() {
        val out = outputDir.get().asFile
        out.mkdirs()
        enChangelog.get().asFile.copyTo(out.resolve("CHANGELOG.md"), overwrite = true)
        zhChangelog.get().asFile.copyTo(out.resolve("CHANGELOG_ZH.md"), overwrite = true)
    }
}

abstract class GenerateBrushManifestTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val assetsDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val root = assetsDir.get().asFile
        val out = outputDir.get().asFile
        out.mkdirs()
        val sections = listOf("brushes", "patterns", "paintoppresets")
        val overallMd = MessageDigest.getInstance("MD5")
        val sectionJson = LinkedHashMap<String, List<Pair<String, String>>>()

        for (dirName in sections) {
            val dir = root.resolve(dirName)
            val entries = ArrayList<Pair<String, String>>()
            if (dir.isDirectory) {
                val buf = ByteArray(16 * 1024)
                dir.listFiles()
                    ?.filter { it.isFile }
                    ?.sortedBy { it.name }
                    ?.forEach { f ->
                        val fileMd = MessageDigest.getInstance("MD5")
                        f.inputStream().use { stream ->
                            while (true) {
                                val n = stream.read(buf)
                                if (n <= 0) break
                                fileMd.update(buf, 0, n)
                            }
                        }
                        val hex = fileMd.digest().joinToString("") { b -> "%02x".format(b) }
                        entries.add(f.name to hex)
                        overallMd.update(dirName.toByteArray())
                        overallMd.update(0)
                        overallMd.update(f.name.toByteArray())
                        overallMd.update(0)
                        overallMd.update(hex.toByteArray())
                    }
            }
            sectionJson[dirName] = entries
        }
        val overallHash = overallMd.digest().joinToString("") { b -> "%02x".format(b) }

        fun escapeJson(s: String): String = buildString(s.length + 4) {
            append('"')
            for (c in s) {
                when (c) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> append(c)
                }
            }
            append('"')
        }

        val json = buildString(16384) {
            append("{\n")
            append(" \"version\": 1,\n")
            append(" \"hash\": ").append(escapeJson(overallHash)).append(",\n")
            sections.forEachIndexed { sIdx, sec ->
                append(" ").append(escapeJson(sec)).append(": {\n")
                val list = sectionJson.getValue(sec)
                list.forEachIndexed { idx, (name, md5) ->
                    append("  ").append(escapeJson(name)).append(": ").append(escapeJson(md5))
                    if (idx + 1 < list.size) append(",")
                    append("\n")
                }
                append(" }")
                if (sIdx + 1 < sections.size) append(",")
                append("\n")
            }
            append("}\n")
        }
        out.resolve("brush_factory_manifest.json").writeText(json)
    }
}

android {
    namespace = "com.reverie.paint"
    compileSdk = 36

    ndkVersion = "25.2.9519653"

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "top.reverienook.paint"
        // 测试分发包名: ./gradlew assembleRelease -PappIdSuffix=.beta
        // 指定后生成独立包名 (top.reverienook.paint.beta) 的测试包, 与正式版同装互不影响;
        // 不指定时为 null, 默认构建行为完全不变
        applicationIdSuffix = project.findProperty("appIdSuffix") as? String
        if (project.hasProperty("appIdSuffix")) {
            versionNameSuffix = "-test"
        }
        minSdk = 23
        targetSdk = 33
        versionCode = 1
        versionName = "2.0.0-Preview1"

        buildConfigField("String", "AIFADIAN_API_TOKEN", "\"$aifadianApiToken\"")
        buildConfigField("String", "AIFADIAN_USER_ID", "\"$aifadianUserId\"")
        buildConfigField("String", "TELEMETRY_ENDPOINT", "\"$telemetryEndpoint\"")
        buildConfigField("String", "TELEMETRY_KEY", "\"$telemetryKey\"")
        buildConfigField("String", "NEWS_FEED_URL", "\"$newsFeedUrl\"")
        buildConfigField("String", "GRAPHICS_CORE_VERSION", "\"$graphicsCoreVersion\"")
        val builtinBrushAssetsHash: String = run {
            val md = MessageDigest.getInstance("MD5")
            listOf("brushes", "patterns", "paintoppresets").forEach { dirName ->
                val d = file("src/main/assets/$dirName")
                if (d.exists()) {
                    d.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(d).path }.forEach { f ->
                        md.update(f.relativeTo(d).path.toByteArray())
                        md.update(f.length().toString().toByteArray())
                        val buf = ByteArray(4096)
                        f.inputStream().use { stream ->
                            val n = stream.read(buf)
                            if (n > 0) md.update(buf, 0, n)
                        }
                    }
                }
            }
            md.digest().joinToString("") { b -> "%02x".format(b) }
        }
        buildConfigField("String", "BUILTIN_BRUSH_ASSETS_HASH", "\"$builtinBrushAssetsHash\"")

        // 无 adb 真机 A/B 用的"液化实验档位": ./gradlew assembleDebug -PlqTestProfile=<n>
        //   0(默认) = 不改任何默认行为(一切照旧由 debug property 控制)
        //   1 = 默认开 AGSL 预览 + latest-state-wins(2 步/帧)   ← 目标形态
        //   2 = 默认开引擎侧 CPU 预览 + latest-state-wins(2 步/帧)(2A-2 对照)
        //   3 = 默认开 AGSL 预览 + 不做 latest-state-wins(对照调度)
        // 只改"默认值": 任一项仍可被对应 property 覆盖(见 docs/architecture/RENDER-OPTIMIZATION.md §4.11)
        val lqTestProfile = (project.findProperty("lqTestProfile") as? String)?.toIntOrNull() ?: 0
        buildConfigField("int", "LQ_TEST_PROFILE", lqTestProfile.toString())

        // 液化预览"代理分辨率"百分比(无 adb 做 Proxy Resolution 实验): ./gradlew assembleDebug -PlqProxy=<10..100>
        //   100(默认) = 源纹理全分辨率(与历史行为逐像素一致)
        //   75/50/25  = 源纹理按比例下采样(几何不变, 纹理带宽/显存随之下降)
        // 运行时可用 `setprop debug.reverie.lqproxy <n>` 覆盖(见 docs/architecture/RENDER-OPTIMIZATION.md 实验 A)
        val lqProxyPercent =
            ((project.findProperty("lqProxy") as? String)?.toIntOrNull() ?: 100).coerceIn(10, 100)
        buildConfigField("int", "LQ_PROXY_PERCENT", lqProxyPercent.toString())

        // ABI 支持: 默认构建 arm64-v8a。通过 -PtargetAbis=arm64-v8a,armeabi-v7a 或 -PenableAbiSplits=true 开启分包
        val targetAbisProp = (project.findProperty("targetAbis") as? String)
        val enableAbiSplits = project.hasProperty("enableAbiSplits") || (targetAbisProp?.contains(",") == true)
        val configuredAbis = targetAbisProp?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?: if (enableAbiSplits) listOf("arm64-v8a", "armeabi-v7a") else listOf("arm64-v8a")

        if (!enableAbiSplits) {
            ndk {
                abiFilters += configuredAbis
            }
        }
        if (buildNative) {
            externalNativeBuild {
                cmake {
                    cppFlags += "-std=c++17"
                    // 16KB 页面对齐 (Android 15+)
                    cppFlags += "-Wl,-z,max-page-size=16384"
                    arguments +=
                        buildList {
                            add("-DCMAKE_BUILD_TYPE=Release")
                            add("-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384")
                            // 追加自定义 CMake 参数, 例如:
                            // ./gradlew assembleDebug -PbuildNative -PcmakeArgs="-DQT_ANDROID_DIR=/opt/Qt6"
                            val cmakeArgs =
                                (project.findProperty("cmakeArgs") as? String)
                                    ?.split(" ")
                                    ?.filter { it.isNotBlank() }
                            if (cmakeArgs != null) addAll(cmakeArgs)
                        }
                }
            }
        }
    }

    val enableAbiSplits = project.hasProperty("enableAbiSplits") ||
        ((project.findProperty("targetAbis") as? String)?.contains(",") == true)
    if (enableAbiSplits) {
        splits {
            abi {
                isEnable = true
                reset()
                include("arm64-v8a", "armeabi-v7a")
                isUniversalApk = false
            }
        }
    }

    if (buildNative) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }

    val keystorePath = providers.environmentVariable("ANDROID_KEYSTORE_PATH").orNull
        ?: (project.findProperty("ANDROID_KEYSTORE_PATH") as? String)
        ?: localProps.getProperty("ANDROID_KEYSTORE_PATH")

    val keystorePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orNull
        ?: (project.findProperty("ANDROID_KEYSTORE_PASSWORD") as? String)
        ?: localProps.getProperty("ANDROID_KEYSTORE_PASSWORD")

    val keyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").orNull
        ?: (project.findProperty("ANDROID_KEY_ALIAS") as? String)
        ?: localProps.getProperty("ANDROID_KEY_ALIAS")

    val keyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").orNull
        ?: (project.findProperty("ANDROID_KEY_PASSWORD") as? String)
        ?: localProps.getProperty("ANDROID_KEY_PASSWORD")

    val hasReleaseSigning =
        !keystorePath.isNullOrEmpty() &&
        !keystorePassword.isNullOrEmpty() &&
        !keyAlias.isNullOrEmpty() &&
        !keyPassword.isNullOrEmpty() &&
        file(keystorePath).isFile

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = file(keystorePath!!)
                storePassword = keystorePassword
                this.keyAlias = keyAlias
                this.keyPassword = keyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            } else {
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }


    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    packaging {
        jniLibs {
            // Compress the native libs so the APK stays small on disk;
            // they're extracted (and decompressed) at install time.
            useLegacyPackaging = true
            // Use Android zlib even when an old jniLibs directory still contains the NDK link stub.
            excludes += "**/libz.so"
            pickFirsts += listOf("**/libreverie_jni.so", "**/libreverie_core.so")
        }
    }

    // The painting controls use the same vector files through Compose Resources on both targets.
    sourceSets.getByName("main").res.srcDir(rootProject.file("studio-ui/src/commonMain/painting-res"))

    lint {
        baseline = file("lint-baseline.xml")
        abortOnError = true
        disable += "MissingTranslation"
    }
}

androidComponents {
    onVariants { variant ->
        val taskName = "sync${variant.name.replaceFirstChar { it.uppercase() }}ChangelogAssets"
        val syncTask = tasks.register<SyncChangelogAssetsTask>(taskName) {
            enChangelog.set(rootProject.layout.projectDirectory.file("CHANGELOG.md"))
            zhChangelog.set(rootProject.layout.projectDirectory.file("CHANGELOG_ZH.md"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(syncTask, SyncChangelogAssetsTask::outputDir)

        val manifestTaskName = "generate${variant.name.replaceFirstChar { it.uppercase() }}BrushManifest"
        val manifestTask = tasks.register<GenerateBrushManifestTask>(manifestTaskName) {
            assetsDir.set(project.layout.projectDirectory.dir("src/main/assets"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(manifestTask, GenerateBrushManifestTask::outputDir)
    }
}

if (usePrebuiltJni) {
    val copyPrebuiltJniLibs by tasks.registering(Copy::class) {
        from(rootProject.file("third_party/android-native-libs"))
        into(file("src/main/jniLibs/arm64-v8a"))
        include("*.so")
    }

    tasks.matching {
        it.name.contains("NativeLibs") || it.name.contains("JniLibFolders")
    }.configureEach {
        dependsOn(copyPrebuiltJniLibs)
    }
}

dependencies {
    implementation(project(":workspace-core"))
    implementation(project(":document-core"))
    implementation(project(":studio-ui"))
    implementation(files("libs/Qt6Android.jar"))
    implementation(platform("androidx.compose:compose-bom:2026.05.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("io.github.reverienook:revo-ui:0.1.3")
    implementation("com.materialkolor:material-color-utilities:4.1.1")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("dev.chrisbanes.haze:haze:1.7.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // 超低延迟前缓冲渲染组件 (API 29+, 用于笔尖前沿单缓冲直出)
    // 1.1.0-beta01 (2026-10-07) 修掉了 1.0.4 会空指针崩溃的拆解竞态:
    //   - teardown 时改在 GL 线程释放 SurfaceControl (1.0.4 在调用线程释放, 与系统事务完成回调赛跑)
    //   - release() 后 unparent SurfaceControl 并清引用 (1.0.4 的残留引用会被系统回调打到)
    //   - surface 重建期的冗余绘制/卡顿, 以及不保留缓冲内容设备上的显示异常
    // 现场: 华为鸿蒙机型 SIGSEGV @ libgraphics-core.so (系统 libgui NdkDelegator 事务完成线程)
    implementation("androidx.graphics:graphics-core:$graphicsCoreVersion")
    // 已永久移除 androidx.input:input-motionprediction: 其 native MotionPredictor 在预测模型
    // 缺失/损坏的机型上走 LOG_ALWAYS_FATAL 直接 abort 整个进程, Java 侧 catch 无法拦截。
    // 详见 docs/incidents/INCIDENT-1.11.4-MOTIONPREDICTOR-ABORT.md, 禁令由 scripts/check_architecture.sh 守护。
    // ONNX Runtime 供已授权的插件在端侧运行模型
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    // 桌面小组件 (Jetpack Glance 声明式组件与 Material 3 动态取色)
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.glance:glance-material3:1.1.1")
    implementation("androidx.work:work-runtime") {
        version { strictly("2.11.2") }
        because("WorkManager 2.12 requires API 24, while ReveriePaint supports API 23")
    }

    testImplementation("junit:junit:4.13.2")
    // android.jar 的 org.json 在 JVM 单测里是桩实现，brushstore 的 JSON 读写需要真实现
    testImplementation("org.json:json:20240303")
}
