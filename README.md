# KotlinMCUI Minecraft backend

本分支适配 Fabric 1.20.1，核心库使用相邻 `../kotlinmcui/build/libs` 中配套的 jar 与 sources。先在核心仓库执行 `./gradlew build`，再在本仓库执行 `./gradlew build`。

统一指针适配及当前来源能力见 [指针输入](docs/dev/pointer-input.md)。核心的 TestMultiPointerPage 可由可选 demo artifact 预览；GLFW 鼠标事件不代表原生多点/笔压来源。

正式调用文档集中在 [核心仓库](https://github.com/2894638479/KotlinMCUI)。
