## v1.0.0-alpha.35.1-bundles

Install **one** bundle in `mods/` for your game, loader and side. Each includes KotlinMCUI Core **35.1** and one backend **35.1**. Remove both standalone jars first. Install the external dependencies separately.

按游戏版本、加载器和用途**只选一行**，下载整合包放入 `mods/`。已包含 Core 和后端各一份，请先移除两个分包。仍需安装表中列出的外部前置。

| Side / 用途 | Minecraft | Loader | Required / 必装前置 | Core + backend | Backend only |
| --- | --- | --- | --- | --- | --- |
| Client · 客户端 | 1.20.1 | Fabric | Fabric API, FLK | [整合包 · Bundle](https://github.com/2894638479/KotlinMCUI-backend/releases/download/v1.0.0-alpha.35.1-bundles/KotlinMCUI-bundle-1.0.0-alpha.35.1%2Bfabric%2B1.20.1.jar) | [后端分包](https://github.com/2894638479/KotlinMCUI-backend/releases/tag/v1.0.0-alpha.35.1-fabric-1.20.1) |
| Client · 客户端 | 26.2 | Fabric | Fabric API, FLK | [整合包 · Bundle](https://github.com/2894638479/KotlinMCUI-backend/releases/download/v1.0.0-alpha.35.1-bundles/KotlinMCUI-bundle-1.0.0-alpha.35.1%2Bfabric%2B26.2.jar) | [后端分包](https://github.com/2894638479/KotlinMCUI-backend/releases/tag/v1.0.0-alpha.35.1-fabric-26.2) |
| Client · 客户端 | 1.20.1 | Forge 47.x | KFF ≥ 4.12.0 (4.x) | [整合包 · Bundle](https://github.com/2894638479/KotlinMCUI-backend/releases/download/v1.0.0-alpha.35.1-bundles/KotlinMCUI-bundle-1.0.0-alpha.35.1%2Bforge%2Bkff%2B1.20.1.jar) | [后端分包](https://github.com/2894638479/KotlinMCUI-backend/releases/tag/v1.0.0-alpha.35.1-forge-kff-1.20.1) |
| Client · 客户端 | 1.21.1 | NeoForge 21.1.x | KFF ≥ 5.12.0 (5.x) | [整合包 · Bundle](https://github.com/2894638479/KotlinMCUI-backend/releases/download/v1.0.0-alpha.35.1-bundles/KotlinMCUI-bundle-1.0.0-alpha.35.1%2Bneo%2Bkff%2B1.21.1.jar) | [后端分包](https://github.com/2894638479/KotlinMCUI-backend/releases/tag/v1.0.0-alpha.35.1-neo-kff-1.21.1) |
| Headless · 无界面 | 1.20.1 / 26.2 | Fabric | FLK | [整合包 · Bundle](https://github.com/2894638479/KotlinMCUI-backend/releases/download/v1.0.0-alpha.35.1-bundles/KotlinMCUI-bundle-1.0.0-alpha.35.1%2Bheadless%2Bfabric.jar) | [后端分包](https://github.com/2894638479/KotlinMCUI-backend/releases/tag/v1.0.0-alpha.35.1-headless-fabric) |
| Headless · 无界面 | 1.21.1 | NeoForge 21.1.x | None · 无 | [整合包 · Bundle](https://github.com/2894638479/KotlinMCUI-backend/releases/download/v1.0.0-alpha.35.1-bundles/KotlinMCUI-bundle-1.0.0-alpha.35.1%2Bheadless%2Bneoforge.jar) | [后端分包](https://github.com/2894638479/KotlinMCUI-backend/releases/tag/v1.0.0-alpha.35.1-headless-neoforge) |

- **FLK**: [Fabric Language Kotlin](https://modrinth.com/mod/fabric-language-kotlin) ≥ `1.14.1+kotlin.2.4.20`; Fabric Loader ≥ 0.19.5. [Fabric API](https://modrinth.com/mod/fabric-api) is required only for the in-game graphical backend. Mod Menu is optional. Fabric Headless 无须 Fabric API。
- **KFF**: [Kotlin for Forge](https://www.curseforge.com/minecraft/mc-mods/kotlin-for-forge). NeoForge **Headless** was tested both with and without KFF 5.12.0. NeoForge Headless 无需另装 KFF，游戏内图形后端仍需要。
- **Headless**: install on a client or dedicated server independently. No in-game UI. 无游戏内界面，可按需单独装在客户端或专服。不要与游戏内图形后端混装。
- **Separate jars / 分开安装**: [Core only · 单 Core](https://github.com/2894638479/KotlinMCUI/releases/tag/v1.0.0-alpha.35.1) + one standalone backend above. For development, keep using the separate Maven coordinates. 开发依赖仍用分包坐标。
