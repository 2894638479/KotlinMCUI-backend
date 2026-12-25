# Changelog

发版时，`publishMods` 使用与发行 tag 同名的二级标题下的正文。

## v1.0.0-alpha.35.1-headless-fabric

Fabric 无界面后端，可在客户端或专服独立运行 KotlinMCUI 入口。已核对 Minecraft 1.20.1 与 26.2。需要 Fabric Loader 0.19.5 或更高版本、Fabric Language Kotlin 1.14.1+kotlin.2.4.20 或更高版本，以及 Core `1.0.0-alpha.35.1` 或 SPI 35 后续修订版。由旧版本升级时请同时更新 Core 和后端。

加载器要求 Minecraft 1.20.1 或以上，日志由游戏提供。更旧的游戏请使用原有配套版本。无游戏内界面。与客户端图形后端共用模组 ID，请只装其中一份。本次仅核验 Headless 独立运行，未确认与 Window 联用。

Headless Fabric backend for client or dedicated server entry points, checked on Minecraft 1.20.1 and 26.2. Requires Fabric Loader 0.19.5+, Fabric Language Kotlin 1.14.1+kotlin.2.4.20+ and Core `1.0.0-alpha.35.1` or a later revision of Alpha SPI 35. Upgrade both jars together from previous versions.

The loader requires Minecraft 1.20.1 or later. Logging uses the game's SLF4J provider. Keep the previous matching release on older games. No in-game UI. Choose one backend per instance. The headless and graphical builds share a mod ID. Only standalone Headless operation is covered here; pairing with Window is not verified.

## v1.0.0-alpha.18

- 迁移到核心的入口新模型（入口只由一个注册文件声明，端写在文件里）；
- `DslRuntime.launch()` 在平台发布成功后调用一次，作为入口的第二阶段；
- 平台与根拆分之后删掉了"装了 window 就礼让"的规则：两个后端的输出本来就不竞争。
