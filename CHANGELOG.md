## v1.0.0-alpha.35.1-bundles-forge-klf

**Forge 1.20.1 · Java 17 · Core 35.1 + backend 35.1.** Install ONE bundle instead of the two standalone jars. 两种整合包按用途二选一，已含 Core 与后端，请勿再装分包。

| Side / 用途 | Core + backend / 整合包 | Backend only / 单后端 |
| --- | --- | --- |
| Client / 游戏客户端 | [Client · KLF](https://github.com/2894638479/KotlinMCUI-backend/releases/download/v1.0.0-alpha.35.1-bundles-forge-klf/KotlinMCUI-bundle-1.0.0-alpha.35.1%2Bforge%2Bklf%2B1.20.1.jar) | [Client backend](https://github.com/2894638479/KotlinMCUI-backend/releases/tag/v1.0.0-alpha.35.1-forge-klf-1.20.1) |
| Headless / 无界面专服 | [Headless · KLF](https://github.com/2894638479/KotlinMCUI-backend/releases/download/v1.0.0-alpha.35.1-bundles-forge-klf/KotlinMCUI-bundle-1.0.0-alpha.35.1%2Bheadless%2Bforge.jar) | [Headless backend](https://github.com/2894638479/KotlinMCUI-backend/releases/tag/v1.0.0-alpha.35.1-headless-forge) |

**Required / 两种装法均需另装**: [KotlinLangForge](https://modrinth.com/mod/kotlin-lang-forge/version/65n5joUb) + [Preloading Tricks](https://modrinth.com/mod/preloading-tricks/version/IaZWHLw3). Tested / 实测：Forge 47.4.6, KLF `2.15.0-k2.4.20-2.0+forge`, Preloading Tricks `4.0.1`.

- The tested KLF file is named `KotlinLangForge-kff-compat-…jar`. KFF itself is not required. 请选择文件名含 `kff-compat` 的 KLF，无需另装 KFF；如其他模组依赖 KFF，请保留。
- Install Headless only on dedicated servers that need KotlinMCUI. 仅在专服需要 KotlinMCUI 入口时安装 Headless。
- For separate jars or development use [Core only / 单 Core](https://github.com/2894638479/KotlinMCUI/releases/tag/v1.0.0-alpha.35.1) + the corresponding backend above.
- [Fabric, NeoForge and the original Forge KFF client / 其他整合包](https://github.com/2894638479/KotlinMCUI-backend/releases/tag/v1.0.0-alpha.35.1-bundles). The KFF client still requires KFF. 原版 Forge KFF 客户端仍需 KFF，不能仅替换语言提供者。
