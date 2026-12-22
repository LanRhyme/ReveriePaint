plugins {
    id("com.android.application") version "9.3.1" apply false
    id("com.android.kotlin.multiplatform.library") version "9.3.1" apply false
    kotlin("multiplatform") version "2.4.21" apply false
    // AGP 内置 Kotlin 默认加载 2.2，显式对齐 RevoUI 的 Kotlin 元数据与 Compose 编译器
    kotlin("jvm") version "2.4.21" apply false
    kotlin("plugin.compose") version "2.4.21" apply false
}
