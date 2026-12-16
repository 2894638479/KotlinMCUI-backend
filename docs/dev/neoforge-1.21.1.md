# NeoForge 1.21.1 + Kotlin for Forge

本分支用 Java 21、NeoForge 21.1.219、KFF 5.12.0 构建。KFF 的语言加载器版本和模组依赖范围分开声明。

`gradle.properties` 中的 `spi_version` 和 `revision` 决定后端版本 `1.0.0-alpha.<SPI 代号>.<修订号>`。后端编译始终使用同代 Core 的第 1 版，不随后端修订号变化。运行时，`neoforge.mods.toml` 要求 Core 不低于编译基线且低于下一代，例如 SPI 35 对应 `[1.0.0-alpha.35.1,1.0.0-alpha.36)`。

Core 是独立模组。本地有同级 `../kotlinmcui` 时，先在 Core 构建该编译基线的 `jar` 和 `sourcesJar`。没有同级目录时，Gradle 从 JitPack 解析 `com.github.2894638479:KotlinMCUI:v<编译基线版本>`。

## 发布与消费

推送分支只做 CI 验证。新建本目标的发行 tag 时，Gradle 核对完整的 `refs/tags/<版本标签>` 和 `CHANGELOG.md` 中同名的二级标题及正文，构建并验证本地 Maven 发布后才上传 GitHub、Modrinth 和 CurseForge。

JitPack 使用 tag 作为 Maven 版本，例如 `com.github.2894638479:KotlinMCUI-backend:v1.0.0-alpha.35.1-neo-kff-1.21.1`。NeoForge 1.21.1 直接使用 `jar`，不做 Fabric 式重映射。后端 POM 将 Core 标为 `provided`，消费项目须显式声明同代 Core 和适用的 KFF；运行时仍须同时安装三个模组。

## 客户端归属

- 只有客户端的模组构造路径安装 `Metadata`、发现入口并注册 `IConfigScreenFactory`。两个 Mixin 都只在客户端应用。Minecraft 构造完成后发布 `Utils`，发布成功才执行 `DslRuntime.launch()`。此时尚未建根，不能在启动回调中使用游戏页面工厂。
- 与 Fabric 的驱动策略不同，本分支保持原有的客户端行为：自行创建并驱动自己的 Root、预览和 GLFW 输入，不从 Runtime 取得 Root。只在本根正在驱动且尚未关闭时，`Utils.screenFactory` 返回它的工厂。
- 外部 `createScreen()` 只创建 holder。调用 `show()` 或把原生 `screen` 交给 Minecraft 后，`added()` 挂载到创建页的根。配置按钮直接交回原生 Screen；DSL 内打开子页使用当前根。NeoForge 重新设置同一个 Screen 时也可能调用 `added()`，不可重复挂载。
- `removed()` 只卸载，覆盖页返回时父页保留状态。DSL 关闭请求与原生返回共用 `onClose()`。在游戏线程确认请求页仍是当前页后切回父页；`ScreenEvent.Opening` 可取消或改写目标，所以必须确认请求页已离开且已卸载，才能销毁一次。清理异常不能触发第二次默认返回。
- GLFW 先把输入交给本根，未消费的事件回传原回调。下一帧 GUI flush 前按物理尺寸更新根矩形并绘制，加载遮罩期间跳过绘制。保留 1.21.1 的原生字体、物品、裁剪与即时提交路径。图片后台解码，只在客户端线程注册或释放纹理。
