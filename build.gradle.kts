import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    id("net.neoforged.moddev")
    kotlin("jvm")
    id("me.modmuss50.mod-publish-plugin") version "2.2.1"
}

// Read through `providers` rather than `by project`, which captures the project into the delegate
// and is deprecated.
fun gradleProperty(name: String) = providers.gradleProperty(name).get()

val maven_group = gradleProperty("maven_group")
val archives_base_name = gradleProperty("archives_base_name")
val license = gradleProperty("license")
val mod_version = gradleProperty("mod_version")
val mod_id = gradleProperty("mod_id")
val mod_name = gradleProperty("mod_name")
val mod_description = gradleProperty("mod_description")
val mod_authors = gradleProperty("mod_authors")
val mod_github = gradleProperty("mod_github")
val mod_issues = gradleProperty("mod_issues")
val mod_mcmod = gradleProperty("mod_mcmod")
val mod_modrinth = gradleProperty("mod_modrinth")
val mod_curseforge = gradleProperty("mod_curseforge")
val icon = gradleProperty("icon")

val kotlin_version = gradleProperty("kotlin_version")
val java_version = gradleProperty("java_version")
val toolkit_version = gradleProperty("toolkit_version")
val kotlinmcui_version = gradleProperty("kotlinmcui_version")
val kotlinmcui_version_range = gradleProperty("kotlinmcui_version_range")
val minecraft_version = gradleProperty("minecraft_version")
val minecraft_version_range = gradleProperty("minecraft_version_range")
val loader = gradleProperty("loader")
val loader_version = gradleProperty("loader_version")
val loader_version_range = gradleProperty("loader_version_range")
val coroutines_version = gradleProperty("coroutines_version")
val serialization_version = gradleProperty("serialization_version")
val slf4j_version = gradleProperty("slf4j_version")

base.archivesName = archives_base_name

group = maven_group
// A headless jar carries no game version in its name on purpose: it runs on every one of them.
version = listOf(mod_version, "headless", loader).joinToString(separator = "+")

val branch = "headless-$loader"

repositories {
    mavenCentral()
    maven("https://thedarkcolour.github.io/KotlinForForge/")
    maven("https://jitpack.io")
}


neoForge {
    version = loader_version
    // No mixins: this backend never touches a Minecraft class, so the only run left is the
    // dedicated server, which is the side this backend exists for.
    runs {
        create("server") {
            server()
        }
        configureEach {
            gameDirectory = File("run")
        }
    }
    mods {
        create(mod_id) {
            sourceSet(sourceSets.main.get())
        }
    }
}

configurations.all {
    resolutionStrategy {
        cacheChangingModulesFor(0, "seconds")
        force("it.unimi.dsi:fastutil:8.5.12")
    }
}

/** Kotlin and the framework's other runtime dependencies travel inside the jar. See tasks.jar. */
val bundledKotlin by configurations.creating

dependencies {
    // Compiled against normally, and unpacked into the jar by tasks.jar.
    listOf(
        "org.jetbrains.kotlin:kotlin-stdlib:$kotlin_version",
        "org.jetbrains.kotlinx:kotlinx-coroutines-core:$coroutines_version",
        "org.jetbrains.kotlinx:kotlinx-serialization-core:$serialization_version",
        "org.jetbrains.kotlinx:kotlinx-serialization-json:$serialization_version",
        "org.slf4j:slf4j-api:$slf4j_version",
        // A binding as well: without one slf4j becomes a no-op logger and the framework goes silent.
        "org.slf4j:slf4j-jdk14:$slf4j_version",
    ).forEach {
        implementation(it)
        bundledKotlin(it)
    }
    // A sibling core checkout means we are developing against it, so quietly taking the published
    // version instead would build against a different core without saying so. Only a clean checkout
    // that has no sibling (CI, a fresh clone) may take the published coordinate.
    val sibling = rootProject.file("../kotlinmcui")
    if(sibling.isDirectory) {
        val jarFile = sibling.resolve("build/libs/kotlinmcui-$kotlinmcui_version.jar")
        val sourceFile = sibling.resolve("build/libs/kotlinmcui-$kotlinmcui_version-sources.jar")
        check(jarFile.exists()) {
            "the sibling core checkout has no jar: run `./gradlew jar` in ../kotlinmcui (looked for ${jarFile.path})"
        }
        check(sourceFile.exists()) {
            "the sibling core checkout has no sources jar: run `./gradlew sourcesJar` in ../kotlinmcui (looked for ${sourceFile.path})"
        }
        implementation(files(jarFile.path))
        compileOnly(files(sourceFile.path))
    } else {
        implementation("com.github.2894638479:KotlinMCUI:v$kotlinmcui_version")
    }
}

kotlin {
    jvmToolchain(toolkit_version.toInt())
    compilerOptions {
        jvmTarget.set(JvmTarget.valueOf("JVM_$java_version"))
    }
}

java {
    withSourcesJar()
    sourceCompatibility = JavaVersion.valueOf("VERSION_$java_version")
    targetCompatibility = JavaVersion.valueOf("VERSION_$java_version")
    toolchain.languageVersion.set(JavaLanguageVersion.of(java_version.toInt()))
}
tasks.withType<JavaCompile>().configureEach {
    options.release.set(java_version.toInt())
}

val sourcesJar = tasks.named<Jar>("sourcesJar").get()
sourcesJar.exclude("META-INF/neoforge.mods.toml")
sourcesJar.exclude("pack.mcmeta")
sourcesJar.from("LICENSE")

tasks.jar {
    from("LICENSE")
    from(bundledKotlin.map { zipTree(it) }) {
        exclude("META-INF/MANIFEST.MF", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

tasks.processResources {
    val map = mapOf(
        "license" to license,
        "mod_version" to mod_version,
        "mod_id" to mod_id,
        "mod_name" to mod_name,
        "mod_description" to mod_description,
        "mod_authors" to mod_authors,
        "mod_github" to mod_github,
        "mod_issues" to mod_issues,
        "mod_mcmod" to mod_mcmod,
        "mod_modrinth" to mod_modrinth,
        "mod_curseforge" to mod_curseforge,
        "icon" to icon,
        "kotlin_version" to kotlin_version,
        "java_version" to java_version,
        "kotlinmcui_version" to kotlinmcui_version,
        "kotlinmcui_version_range" to kotlinmcui_version_range,
        "minecraft_version" to minecraft_version,
        "minecraft_version_range" to minecraft_version_range,
        "loader" to loader,
        "loader_version" to loader_version,
        "loader_version_range" to loader_version_range,
    )
    inputs.properties(map)
    filesMatching("META-INF/neoforge.mods.toml") { expand(map) }
    filesMatching("pack.mcmeta") { expand(map) }
}

val tag = "v$version".replace('+','-')

val shouldPublish by lazy {
    providers.exec {
        commandLine("git", "ls-remote", "--tags", "origin", "refs/tags/$tag")
    }.standardOutput.asText.get().isBlank()
}
tasks.configureEach {
    if(group == "publishing") enabled = shouldPublish
}

publishMods {
    file = tasks.named<Jar>("jar").flatMap { it.archiveFile }
    additionalFiles.from(sourcesJar.archiveFile)
    changelog = "no changelog."
    type = when {
        mod_version.contains("SNAPSHOT",true) -> ALPHA
        mod_version.contains("alpha",true) -> ALPHA
        mod_version.contains("beta",true) -> BETA
        else -> STABLE
    }
    displayName = "$branch-$mod_version"
    modLoaders.add(loader)

    modrinth {
        accessToken = providers.environmentVariable("MODRINTH_TOKEN")
        projectId = "FjVgWB2Y"
        requires("kotlin-for-forge","kotlinmcui")
        minecraftVersionRange {
            start = minecraft_version
            end = minecraft_version
        }
    }
    curseforge {
        accessToken = providers.environmentVariable("CURSEFORGE_TOKEN")
        projectId = "1460645"
        requires("kotlinmcui")
        // Required on both sides: the core library declares this mod as a hard dependency.
        client = true
        server = true
        minecraftVersionRange {
            start = minecraft_version
            end = minecraft_version
        }
    }
    github {
        accessToken = providers.environmentVariable("GITHUB_TOKEN")
        repository = "2894638479/KotlinMCUI-backend"
        commitish = branch
        tagName = tag
    }
}
