# Fabric 26.2 开发说明

后端 `1.0.0-alpha.35.1`（SPI 35，修订 1）编译固定使用该代首版 Core `1.0.0-alpha.35.1`，不随后端修订号变动。运行时接受同代 Core：`>=1.0.0-alpha.35.1 <1.0.0-alpha.36`。

推送分支只验证构建和本地 Maven 发布。推送与版本、目标一致的标签（本版为 `v1.0.0-alpha.35.1-fabric-26.2`）并通过发行说明和构建检查后，才向三站发布。JitPack 使用同一标签构建 `com.github.2894638479:KotlinMCUI-backend:v1.0.0-alpha.35.1-fabric-26.2`，无需重映射。后端 POM 将 Core 标为 `provided`；消费项目须直接声明 Core，不能依赖后端传递引入它。

使用 JDK 25、Fabric Loader ≥ 0.19.5、Fabric Language Kotlin ≥ 1.14.1+kotlin.2.4.20 和 Fabric API（开发环境用 0.154.2+26.2）。语言文件和贴图依赖 API 的资源加载器。Mod Menu 20.0.3 可选，配置入口单独加载。

- Fabric 的 main 入口只安装元数据、发现入口和读取配置。Minecraft 构造完成后，发布 Utils 成功才运行 launch。随后后端创建自己的 Root；仅发布成功的一方接管输入、GUI 和预览。launch 中还不能从外部建页。
- 客户端线程的 createScreen、DSL 子页和 Mod Menu 配置共用游戏根的工厂。创建时记住父屏，显示或交给游戏设置原生 Screen 后才挂载。打开子页时仅卸载父页并取消 IME 焦点。返回请求只处理当前页；切回父屏且确认原页卸载后才销毁原页，不能复用已关闭的 holder。
- GLFW 事件交给根，未消费的事件回落到原版回调；预编辑仅在 DSL 编辑器需要时截留。下一帧在 Gui.extractRenderState 应用光标前，以物理像素写视口，缩放位姿后构建、布局和绘制。等待 isGameLoadFinished 且加载覆盖层消失，避免 Vulkan 缓存无效管线。图元、字形保存位姿和裁剪快照，三角形还须复制输入数组；最后由游戏统一回放。
- 物品默认组件尚未绑定时（如首次进入标题页），只在临时展示栈上以注册 ID 作为模型 ID，保留数量和显式附魔闪光。此时没有真实耐久上限，不画耐久条，使用不同模型 ID 或依赖额外组件的物品可能显示不完整。组件绑定后使用物品原生默认栈，按实际耐久上限绘制。
- 本地图片在 IO 线程解码，在客户端线程注册、重载及回收；60 秒未使用后逐帧清扫。未实现网络图片加载，沿用默认游戏字体。

构建运行 Gradle 的 build 任务。优先使用 ../kotlinmcui/build/libs 下该代首版 Core 的主包与源码包，两者不齐时按 JitPack 坐标解析。预览可通过 runClient 的 JVM 属性 -Dkotlinmcui.preview=io.github.u2894638479.kotlinmcui.test.TestPage 打开，加 -Dkotlinmcui.preview.capture=true 会截图退出。runVerifyClient 仍接受 KOTLINMCUI_VERIFY 短名（transform、translate、polygon、color、debug、entrypage，默认测试页），时序和结果由 Core 的 DslPreview 管理。
