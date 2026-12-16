# Forge 1.20.1 · Kotlin for Forge

## 构建与安装

用 JDK 17 执行 `./gradlew build`（Windows：`.\gradlew.bat build`）。ForgeGradle 使用 47.4.6、official 映射。

`gradle.properties` 中的 `spi_version` 指定 SPI 代号，`revision` 只控制后端修订号。当前后端为 `1.0.0-alpha.35.1`。编译始终使用该代 Core 的首个修订版：有同级 `../kotlinmcui` 时，先在 Core `1.0.0-alpha.35.1` 构建 `jar sourcesJar`；没有同级仓库时，从 JitPack 解析 `com.github.2894638479:KotlinMCUI:v1.0.0-alpha.35.1`。

客户端安装三件：`build/libs` 下经 `reobfJar` 处理的 `+forge+kff+1.20.1.jar`（非源码包）、同代 Core 和 Kotlin for Forge **4.12.0**（4.x）。Core 的运行时范围为 `[1.0.0-alpha.35.1,1.0.0-alpha.36)`，Core 与后端的修订号不必相同。KFF 既是语言加载器，也提供 Kotlin、反射、协程和序列化；4.11.0 缺少 Core 预览协程调用的 `SpillingKt.nullOutSpilledVariable`，不能作为本分支的运行基线。

## 宿主约定

- `@Mod` 构造时安装元数据，注册 Forge 模组列表的配置页。客户端构造完毕时尝试发布 `Utils`，只有成功者调用 `launch()`。沿用 Forge 的策略：不论进程工具由谁发布，本后端都创建并驱动自己的 Root、HUD、预览与输入。
- 客户端线程上，外部 `createScreen()` 在本后端发布工具且 Root 已就绪、未关闭后可用。它返回 holder 而不显示；`.show()` 或让 Minecraft 显示 `.screen` 才挂载。DSL 内的 `showScreen()` 使用调用页所属根的工厂。
- `added()` 挂载一次，`removed()` 只卸载。Forge 的 Opening 事件可取消切换或保留同一屏。Esc 与 DSL 返回都只处理当前页；换回创建时的父屏且原页确已卸载后才销毁原页。清理回调在进入终态后抛出的普通异常只记录，不重试返回。
- GLFW 将输入交给根，未消费的事件回到原版回调。游戏加载覆盖层消失后，每帧按窗口尺寸更新根、构建与布局页面，最后提交绘制。与同代游戏共用原版 `GuiGraphics`、字体与图集，物品查询走 `ForgeRegistries.ITEMS`。裁剪在进出原版 scissor 前提交批次，不直接恢复 OpenGL 顶点数组。
