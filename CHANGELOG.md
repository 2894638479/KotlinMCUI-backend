# Changelog

发版时，`publishMods` 使用与发行 tag 同名的二级标题下的正文。

## v1.0.0-alpha.35.1-forge-kff-1.20.1

适用于 Minecraft 1.20.1 Forge 47.x 客户端，需 Java 17、Kotlin for Forge 4.12.0 或更高的 4.x 版本，以及 KotlinMCUI Core `1.0.0-alpha.35.1` 或同代更高修订版。由旧版本升级时请同时更新 Core 与后端。

- 客户端界面宿主就绪后，可用 Core 的 `createScreen(...).show()` 打开页面。进入子页再返回时保留父页状态。
- 修复裁剪与原版绘制交错时可能出现的绿屏。

For Minecraft 1.20.1 clients on Forge 47.x with Java 17. Requires Kotlin for Forge 4.12.0 or later in the 4.x series and KotlinMCUI Core `1.0.0-alpha.35.1` or a later revision of Alpha SPI 35. Upgrade Core and the backend together when migrating from the previous numbering scheme.

- Use Core's `createScreen(...).show()` once the client UI host is ready. Returning from a child screen preserves the parent screen's state.
- Fixes a green screen that could occur when mixing clipping with vanilla rendering.
