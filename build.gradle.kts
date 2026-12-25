import me.modmuss50.mpp.PublishModTask

plugins {
    id("me.modmuss50.mod-publish-plugin") version "2.2.1"
}

val release = "1.0.0-alpha.35.1"
val tag = "v$release-bundles-forge-klf"
val publishing = providers.gradleProperty("upload").orNull == "true"
if (publishing) {
    check(System.getenv("GITHUB_REF") == "refs/tags/$tag")
    check(System.getenv("GITHUB_REPOSITORY") == "2894638479/KotlinMCUI-backend")
}

val bundles = mapOf(
    "headless+forge" to "hl+forge",
    "forge+klf+1.20.1" to "fg+klf+1.20.1",
)

publishMods {
    dryRun = !publishing
    type = ALPHA
    for ((suffix, shortId) in bundles) {
        val headless = suffix.startsWith("headless+")
        val jar = layout.projectDirectory.file("build/bundles/KotlinMCUI-bundle-$release+$suffix.jar")
        val id = suffix.replace("+", "_").replace(".", "_")
        val side = if (headless) "Headless server" else "Client"
        val title = "$side · Core + Forge 1.20.1 · KLF · $release"
        val notes = """
            $title

            Includes KotlinMCUI Core and the backend. Install this **instead of** both standalone jars.
            已含 Core 和后端。用本文件替换两个分包，不要重复安装。
            ${if (headless) "Dedicated server only. No GUI. 仅用于无界面专服。" else "Game client only. 仅用于游戏客户端。"}
            Requires / 必装: KotlinLangForge (KLF, Forge 2.0 line) + Preloading Tricks.
            Tested / 实测: Forge 47.4.6, KLF 2.15.0-k2.4.20-2.0+forge, Preloading Tricks 4.0.1.
            Kotlin for Forge (KFF) is not required. 不需要 KFF；其他模组需要时请保留。
        """.trimIndent()

        modrinth("modrinth_$id") {
            accessToken = providers.environmentVariable("MODRINTH_TOKEN")
            projectId = "FjVgWB2Y"
            file = jar
            version = "$release+b+$shortId".also { require(it.length <= 32) }
            displayName = title
            changelog = notes
            modLoaders.add("forge")
            minecraftVersions.add("1.20.1")
            environment = if (headless) DEDICATED_SERVER_ONLY else CLIENT_ONLY
            embeds("kotlinmcui")
            requires("kotlin-lang-forge", "preloading-tricks")
        }
        curseforge("curseforge_$id") {
            accessToken = providers.environmentVariable("CURSEFORGE_TOKEN")
            projectId = "1460645"
            file = jar
            version = "$release+bundle+$suffix"
            displayName = title
            changelog = notes
            modLoaders.add("forge")
            minecraftVersions.add("1.20.1")
            client = !headless
            server = headless
            embeds("kotlinmcui")
            requires("kotlinlangforge", "preloading-tricks")
        }
    }
}

// Publish clients last for launchers that sort by upload time and ignore the side metadata.
val servers = tasks.withType<PublishModTask>().matching { "_headless_" in it.name }
tasks.withType<PublishModTask>().configureEach {
    if ("_headless_" !in name) mustRunAfter(servers)
}
