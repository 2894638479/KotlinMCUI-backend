# KotlinMCUI Headless · Minecraft 1.20.1 Forge

用于 Forge 47.x 专用服务器（Java 17）。本分支基于 Forge 47.4.6 构建，不声明其他游戏版本。它负责加载 KotlinMCUI 服务端入口，不创建窗口、不渲染页面，也不采集输入。

## 安装

将以下两个文件放到服务器的 `mods` 目录：

- `KotlinMCUI-backend-1.0.0-alpha.35.1+headless+forge.jar`，不要使用 `-sources.jar`。
- KotlinMCUI Core `1.0.0-alpha.35.1` 或同代更高修订版，运行时范围为 `[1.0.0-alpha.35.1,1.0.0-alpha.36)`。

本包使用 JavaFML，内含 Kotlin 标准库、协程和序列化运行库，日志由 Forge 提供。无需 Kotlin for Forge。其他模组若也提供这些 Kotlin 库，可能产生重复包冲突；本组合以不另装 Kotlin 运行库为准。

客户端后端和本后端使用相同的模组 ID，不能同装。若使用已内嵌 Core 的整合包，则不要再安装上述两个单包。

## 开发与发布

使用 JDK 17 执行 `./gradlew build publishToMavenLocal`。编译使用公开 JitPack 坐标，不读取同级 Core 源码或构建目录。示例：

```kotlin
repositories { maven("https://jitpack.io") }
dependencies {
    implementation("com.github.2894638479:KotlinMCUI:v1.0.0-alpha.35.1")
    runtimeOnly("com.github.2894638479:KotlinMCUI-backend:v1.0.0-alpha.35.1-headless-forge")
}
```

后端不引用 Minecraft 映射符号。Core 在后端 POM 中的范围为 `provided`，消费方须单独声明。启动时后端根据 Forge 物理端安装元数据，发现并初始化适用入口。只有进程工具发布成功才调用 `launch()`；检测到 Window 后端时仍让出发布权。后端始终创建自己的无输出 Root。

分支推送和 PR 只验证构建。发布必须推送与构建版本一致的 tag（本版为 `v1.0.0-alpha.35.1-headless-forge`）。发布流程在上传前核对完整 tag、发行说明、Modrinth 版本长度、构建和本地 Maven 发布任务。
