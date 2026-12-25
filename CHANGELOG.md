# Changelog

## v1.0.0-alpha.35.1-headless-neoforge

适用于 Minecraft 1.21.1、NeoForge 21.1.x、Java 21 的客户端或专服，可在任一端独立安装。安装 KotlinMCUI Core `1.0.0-alpha.35.1` 或同代 SPI 35 的更高修订版。Kotlin 运行库改由 NeoForge 的 Jar-in-Jar 机制加载，无需 Kotlin for Forge（KFF）。在 NeoForge 21.1.219 专服验证了未安装 KFF、同时安装 KFF 5.12.0 两种组合。不要与游戏内图形后端混装。对应环境的入口会执行初始化和启动回调，不创建游戏界面。

For Minecraft 1.21.1 clients or dedicated servers with NeoForge 21.1.x and Java 21. Install KotlinMCUI Core `1.0.0-alpha.35.1` or a later revision of Alpha SPI 35. NeoForge loads the bundled Kotlin runtime via Jar-in-Jar. Two dedicated server configurations were tested on NeoForge 21.1.219: without Kotlin for Forge (KFF), and with KFF 5.12.0. Do not install the in-game graphical backend in the same instance. Entries for the current environment initialize and launch without a game UI.
