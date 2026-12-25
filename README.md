# KotlinMCUI Headless · NeoForge 1.21.1

用于 Minecraft 1.21.1 客户端或专服，使用 Java 21 和 NeoForge 21.1.x。将本后端与同代 KotlinMCUI Core 一起放入 `mods/`。本版按 Core `1.0.0-alpha.35.1` 编译，运行时要求 `[1.0.0-alpha.35.1,1.0.0-alpha.36)`。不要同时安装游戏内图形后端或另一份已包含本后端的整合包。

对应环境的入口会执行 `initialize()` 与 `launch()`。后端只提供无图形输出的运行环境，不会显示游戏界面，也不向外部提供游戏页面工厂。

Kotlin 运行库由 NeoForge 的 Jar-in-Jar 机制加载，不要求 Kotlin for Forge（KFF）。在 NeoForge 21.1.219 上仅验证了两种组合：**未安装 KFF**、**同时安装 KFF 5.12.0**。未验证其他 KFF 版本或包含其他 Kotlin 运行库的模组组合。

## 开发依赖

从 JitPack 显式声明 Core 与后端。后端的 Maven POM 将 Core 标为 `provided`，不会传递引入第二份 Core。

```kotlin
repositories { maven("https://jitpack.io") }
dependencies {
    implementation("com.github.2894638479:KotlinMCUI:v1.0.0-alpha.35.1")
    runtimeOnly("com.github.2894638479:KotlinMCUI-backend:v1.0.0-alpha.35.1-headless-neoforge")
}
```
