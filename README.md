# KotlinMCUI Headless · Minecraft 1.20.1 Forge · KLF

用于 Forge 47.x 客户端或专服（Java 17）。本分支基于 Forge 47.4.6 构建，不声明其他游戏版本。它负责加载当前环境的 KotlinMCUI 入口，不创建窗口、不渲染页面，也不采集输入。

## 安装

将以下四个文件放到实例的 `mods` 目录：

- `KotlinMCUI-backend-1.0.0-alpha.35.1+headless+forge.jar`，不要使用 `-sources.jar`。
- KotlinMCUI Core `1.0.0-alpha.35.1` 或同代更高修订版，运行时范围为 `[1.0.0-alpha.35.1,1.0.0-alpha.36)`。
- [KotlinLangForge（KLF）](https://modrinth.com/mod/kotlin-lang-forge/version/65n5joUb) 的 Forge 2.0 线发行包，语言提供器范围为 `[2.15.0,3)`。推荐已验证的 `KotlinLangForge-kff-compat-2.15.0-k2.4.20-2.0+forge.jar`。
- [Preloading Tricks 4.0.1](https://modrinth.com/mod/preloading-tricks/version/IaZWHLw3) 主文件 `preloading-tricks-4.0.1.jar`。

KLF 提供 Kotlin 标准库、协程和序列化运行库，后端不再内嵌这些库。Kotlin for Forge（KFF）不能替代 KLF。若没有其他模组需要 KFF，不必安装它。上述组合已在 Forge 47.4.6 专服测试，也验证了与 KFF 4.12.0 同装的情况。

游戏内图形后端和本后端使用相同的模组 ID，不能同装。若使用已内嵌 Core 的整合包，则不要再安装 Core 和后端单包，仍须安装 KLF 和 Preloading Tricks。

## 开发与发布

使用 JDK 17 执行 `./gradlew build publishToMavenLocal`。编译使用公开 JitPack 坐标，不读取同级 Core 源码或构建目录。开发服务器也须按上文安装 KLF 和 Preloading Tricks。消费方声明示例：

```kotlin
repositories { maven("https://jitpack.io") }
dependencies {
    implementation("com.github.2894638479:KotlinMCUI:v1.0.0-alpha.35.1")
    runtimeOnly("com.github.2894638479:KotlinMCUI-backend:v1.0.0-alpha.35.1-headless-forge")
}
```

后端不引用 Minecraft 映射符号。Core 在后端 POM 中的范围为 `provided`，消费方须单独声明。启动时后端根据 Forge 物理端安装元数据，发现并初始化适用入口。只有进程工具发布成功才调用 `launch()`；检测到 Window 后端时仍让出发布权。后端始终创建自己的无输出 Root。

分支推送和 PR 只验证构建。发布必须推送与构建版本一致的 tag（本版为 `v1.0.0-alpha.35.1-headless-forge`）。发布流程在上传前核对完整 tag、发行说明、Modrinth 版本长度、构建和本地 Maven 发布任务。
