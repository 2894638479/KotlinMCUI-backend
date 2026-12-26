# KotlinMCUI Headless · Forge 1.19.3–1.20.4 · KFF

用于 Minecraft 1.19.3、1.19.4、1.20、1.20.1、1.20.2、1.20.3、1.20.4 的 Forge 客户端或专服（Forge 44–49，Java 17）。客户端和专服可独立安装。编译基线仍为 Minecraft 1.20.1 / Forge 47.4.6。它负责加载当前环境的 KotlinMCUI 入口，不创建窗口、不渲染页面，也不采集输入。

## 安装

将以下三个文件放到实例的 `mods` 目录：

- `KotlinMCUI-backend-1.0.0-alpha.35.1+headless+forge+kff.jar`，不要使用 `-sources.jar`。
- KotlinMCUI Core `1.0.0-alpha.35.1` 或同代更高修订版，运行时范围为 `[1.0.0-alpha.35.1,1.0.0-alpha.36)`。
- [Kotlin for Forge（KFF）4.13.0](https://modrinth.com/mod/kotlin-for-forge/version/mgARHmaN) 或更高的 4.x 版本，语言加载器范围为 `[4.13.0,5)`。

KFF 提供 Kotlin 标准库、协程和序列化运行库。本构建不需要 KotlinLangForge（KLF）或 Preloading Tricks。KLF 不能替代 KFF。

KLF 版 Headless、游戏内图形后端与本后端使用相同的模组 ID，只能选一个。若使用已内嵌 Core 的 KFF 版 Headless 整合包，则不要再安装 Core 或后端单包，仍须安装 KFF。

## 开发与发布

使用 JDK 17 执行 `./gradlew build publishToMavenLocal`。编译使用公开 JitPack 坐标，不读取同级 Core 源码或构建目录。开发服务器也须按上文安装 KFF。消费方声明示例：

```kotlin
repositories { maven("https://jitpack.io") }
dependencies {
    implementation("com.github.2894638479:KotlinMCUI:v1.0.0-alpha.35.1")
    runtimeOnly("com.github.2894638479:KotlinMCUI-backend:v1.0.0-alpha.35.1-headless-forge-kff")
}
```

后端不引用 Minecraft 映射符号。Core 在后端 POM 中的范围为 `provided`，消费方须单独声明。启动时后端根据 Forge 物理端安装元数据，发现并初始化适用入口。只有进程工具发布成功才调用 `launch()`；检测到 Window 后端时仍让出发布权。后端始终创建自己的无输出 Root。35.1 与 Window 联用时有已知问题：两者都等待对方启动入口，因此即使游戏启动成功，Window 也不会打开。

分支推送和 PR 只验证构建。发布必须推送与构建版本一致的 tag（本版为 `v1.0.0-alpha.35.1-headless-forge-kff`）。发布流程在上传前核对完整 tag、发行说明、Modrinth 版本长度、构建和本地 Maven 发布任务。
