import me.modmuss50.mpp.PublishModTask

plugins {
    id("me.modmuss50.mod-publish-plugin") version "2.2.1"
}

val release = "1.0.0-alpha.35.1"
val tag = "v$release-bundles"
val publishing = providers.gradleProperty("upload").orNull == "true"
if (publishing) {
    check(System.getenv("GITHUB_REF") == "refs/tags/$tag")
    check(System.getenv("GITHUB_REPOSITORY") == "2894638479/KotlinMCUI-backend")
}

data class Bundle(val suffix: String, val loaderName: String, val games: List<String>, val shortId: String)

val bundles = listOf(
    Bundle("headless+fabric", "fabric", listOf("1.20.1", "26.2"), "hl+fabric"),
    Bundle("headless+neoforge", "neoforge", listOf("1.21.1"), "hl+neo"),
    Bundle("fabric+1.20.1", "fabric", listOf("1.20.1"), "fab+1.20.1"),
    Bundle("fabric+26.2", "fabric", listOf("26.2"), "fab+26.2"),
    Bundle("forge+kff+1.20.1", "forge", listOf("1.20.1"), "fg+kff+1.20.1"),
    Bundle("neo+kff+1.21.1", "neoforge", listOf("1.21.1"), "nf+kff+1.21.1"),
)

publishMods {
    dryRun = !publishing
    type = ALPHA
    for ((suffix, loaderName, games, shortId) in bundles) {
        val headless = suffix.startsWith("headless+")
        val fabric = loaderName == "fabric"
        val jar = layout.projectDirectory.file("build/bundles/KotlinMCUI-bundle-$release+$suffix.jar")
        val id = suffix.replace("+", "_").replace(".", "_")
        val side = if (headless) "Headless" else "Client"
        val loaderTitle = when (loaderName) {
            "fabric" -> "Fabric"
            "forge" -> "Forge"
            else -> "NeoForge"
        }
        val title = "$side · Core + $loaderTitle ${games.joinToString(" / ")} · $release"
        val dependencies = when {
            fabric && headless -> arrayOf("fabric-language-kotlin")
            fabric -> arrayOf("fabric-api", "fabric-language-kotlin")
            headless && loaderName == "neoforge" -> emptyArray()
            else -> arrayOf("kotlin-for-forge")
        }
        val provider = when {
            fabric -> "Fabric Loader ≥ 0.19.5, Fabric Language Kotlin ≥ 1.14.1+kotlin.2.4.20"
            headless && loaderName == "neoforge" -> "NeoForge 21.1.x; verified with and without KFF 5.12.0"
            loaderName == "forge" -> "Forge 47.x, Kotlin for Forge ≥ 4.12.0 (4.x)"
            else -> "NeoForge 21.1.x, Kotlin for Forge ≥ 5.12.0 (5.x)"
        }
        val notes = """
            $title

            Includes KotlinMCUI Core and the backend. Install this **instead of** both standalone jars.
            已含 Core 和后端。用本文件替换两个分包，不要重复安装。
            ${if (headless) "No in-game UI. Install independently on a client or dedicated server. 无游戏内界面，可按需单独装在客户端或专服。" else "Game client only. 仅用于游戏客户端。"}
            External dependencies / 外部前置: ${dependencies.joinToString().ifEmpty { "none / 无" }}.
            $provider
        """.trimIndent()

        modrinth("modrinth_$id") {
            accessToken = providers.environmentVariable("MODRINTH_TOKEN")
            projectId = "FjVgWB2Y"
            file = jar
            version = "$release+b+$shortId".also { require(it.length <= 32) }
            displayName = title
            changelog = notes
            modLoaders.add(loaderName)
            minecraftVersions.addAll(games)
            environment = if (headless) CLIENT_OR_SERVER else CLIENT_ONLY
            embeds("kotlinmcui")
            if (dependencies.isNotEmpty()) requires(*dependencies)
            if (fabric && !headless) optional("modmenu")
        }
        curseforge("curseforge_$id") {
            accessToken = providers.environmentVariable("CURSEFORGE_TOKEN")
            projectId = "1460645"
            file = jar
            version = "$release+bundle+$suffix"
            displayName = title
            changelog = notes
            modLoaders.add(loaderName)
            minecraftVersions.addAll(games)
            client = true
            server = headless
            embeds("kotlinmcui")
            if (dependencies.isNotEmpty()) requires(*dependencies)
            if (fabric && !headless) optional("modmenu")
        }
    }
}

// Publish clients last for launchers that sort by upload time and ignore the side metadata.
val servers = tasks.withType<PublishModTask>().matching { "_headless_" in it.name }
tasks.withType<PublishModTask>().configureEach {
    if ("_headless_" !in name) mustRunAfter(servers)
}
