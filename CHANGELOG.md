# Changelog

发版时，`publishMods` 使用与发行 tag 同名的二级标题下的正文。

## v1.0.0-alpha.35.1-forge-klf-1.20.1

适用于 Minecraft 1.20.1 Forge 47.x 客户端，需 Java 17、KotlinMCUI Core `1.0.0-alpha.35.1` 或同代更高修订版、KotlinLangForge `[2.15.0,3)` 和 Preloading Tricks。已验证 Forge 47.4.6、KotlinLangForge 2.15.0（Kotlin 2.4.20）和 Preloading Tricks 4.0.1。请只安装一个 KotlinMCUI 后端。

使用 KotlinLangForge 加载客户端后端，支持 Core 的 `createScreen(...).show()`，进入子页再返回时保留父页状态。

For Minecraft 1.20.1 clients on Forge 47.x with Java 17. Requires KotlinMCUI Core `1.0.0-alpha.35.1` or a later revision of Alpha SPI 35, KotlinLangForge `[2.15.0,3)` and Preloading Tricks. Tested with Forge 47.4.6, KotlinLangForge 2.15.0 (Kotlin 2.4.20) and Preloading Tricks 4.0.1. Install only one KotlinMCUI backend.

This build uses KotlinLangForge to load the client backend. Open a screen with Core's `createScreen(...).show()` once the host is ready. Returning from a child screen preserves the parent screen's state.

## v1.0.0-alpha.35.1-forge-kff-1.20.1

适用于 Minecraft 1.20.1 Forge 47.x 客户端，需 Java 17、Kotlin for Forge 4.12.0 或更高的 4.x 版本，以及 KotlinMCUI Core `1.0.0-alpha.35.1` 或同代更高修订版。由旧版本升级时请同时更新 Core 与后端。

- 客户端界面宿主就绪后，可用 Core 的 `createScreen(...).show()` 打开页面。进入子页再返回时保留父页状态。
- 修复裁剪与原版绘制交错时可能出现的绿屏。

For Minecraft 1.20.1 clients on Forge 47.x with Java 17. Requires Kotlin for Forge 4.12.0 or later in the 4.x series and KotlinMCUI Core `1.0.0-alpha.35.1` or a later revision of Alpha SPI 35. Upgrade Core and the backend together when migrating from the previous numbering scheme.

- Use Core's `createScreen(...).show()` once the client UI host is ready. Returning from a child screen preserves the parent screen's state.
- Fixes a green screen that could occur when mixing clipping with vanilla rendering.
