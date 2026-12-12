# Changelog

发版时，`publishMods` 使用与发行 tag 同名的二级标题下的正文。

## v1.0.0-alpha.20-fabric-1.20.1

Requires Minecraft 1.20.1 on Fabric, Java 17 or later, and KotlinMCUI Core `1.0.0-alpha.33`.

- Fabric 后端独立持有游戏界面的 Root，并使用当前 Core 的平台接口。
- 返回上一级页面时保留父页状态。关闭子页时，即使页面清理报告普通异常，也会完成已接受的返回操作。
- Modrinth 和 CurseForge 将 Fabric API、Fabric Language Kotlin 和 KotlinMCUI Core 列为必需依赖。Mod Menu 仍是可选项。
- Gradle 和 JitPack 依赖提供重映射后的后端 JAR 和对应源码，Maven 坐标为 `com.github.2894638479:KotlinMCUI-backend:v1.0.0-alpha.20-fabric-1.20.1`。

## v1.0.0-alpha.18

- 迁移到核心的入口新模型（入口只由一个注册文件声明，端写在文件里）；
- `DslRuntime.launch()` 在平台发布成功后调用一次，作为入口的第二阶段；
- 平台与根拆分之后删掉了"装了 window 就礼让"的规则：两个后端的输出本来就不竞争。
