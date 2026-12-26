pluginManagement {
    repositories {
        val isCi = System.getenv("CI") == "true" || System.getenv("GITHUB_ACTIONS") == "true"
        if (!isCi) {
            maven("https://maven.aliyun.com/repository/public")
            maven("https://maven.aliyun.com/repository/google")
        } else {
            maven("https://maven-central.storage-download.googleapis.com/maven2")
        }
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        // 部分镜像先同步 POM，缺少 KMP 的 .module 时会误选空的公共 JAR
        exclusiveContent {
            forRepository {
                mavenCentral {
                    name = "RevoCentral"
                    metadataSources { gradleMetadata() }
                }
            }
            filter { includeGroup("io.github.reverienook") }
        }
        val isCi = System.getenv("CI") == "true" || System.getenv("GITHUB_ACTIONS") == "true"
        if (!isCi) {
            maven("https://maven.aliyun.com/repository/public")
            maven("https://maven.aliyun.com/repository/google")
        } else {
            maven("https://maven-central.storage-download.googleapis.com/maven2")
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "ReveriePaint"
include(":app", ":workspace-core", ":document-core", ":studio-ui", ":desktop")

// 仅在显式指定源码路径时替换依赖，普通构建始终使用发布版
providers.gradleProperty("revoUiPath").orNull?.let { path ->
    val checkout = rootDir.resolve(path)
    require(
        path.isNotBlank() && checkout.resolve("settings.gradle.kts").isFile &&
            checkout.resolve("revo-ui/build.gradle.kts").isFile
    ) { "revoUiPath must point to the RevoUI checkout, e.g. -PrevoUiPath=../RevoUI" }
    includeBuild(checkout) {
        dependencySubstitution {
            substitute(module("io.github.reverienook:revo-ui")).using(project(":revo-ui"))
        }
    }
}
