import org.gradle.api.attributes.java.TargetJvmVersion
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("net.minecraftforge.gradle")
    id("idea")
    kotlin("jvm")
    id("me.modmuss50.mod-publish-plugin") version "2.2.1"
}

/** Reads a value from `gradle.properties`, failing the build when it is missing. */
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
val coroutines_version = gradleProperty("coroutines_version")
val serialization_version = gradleProperty("serialization_version")
val slf4j_version = gradleProperty("slf4j_version")
val java_version = gradleProperty("java_version")
val toolkit_version = gradleProperty("toolkit_version")
val kotlinmcui_version = gradleProperty("kotlinmcui_version")
val kotlinmcui_version_range = gradleProperty("kotlinmcui_version_range")
val minecraft_version = gradleProperty("minecraft_version")
val minecraft_version_range = gradleProperty("minecraft_version_range")
val loader = gradleProperty("loader")
val loader_version = gradleProperty("loader_version")
val loader_version_range = gradleProperty("loader_version_range")

/** `1_8` -> 8, `17` -> 17: the same spelling is used for javac's `--release` and for `JVM_$name`. */
val java_release = java_version.removePrefix("1_").toInt()

base.archivesName = archives_base_name

group = maven_group
// A headless jar carries no game version in its name on purpose: it runs on every one of them.
version = listOf(mod_version, "headless", loader).joinToString(separator = "+")

val branch = "headless-$loader"

repositories {
    mavenCentral()
    maven("https://jitpack.io")
}


configurations.all {
    resolutionStrategy {
        cacheChangingModulesFor(0, "seconds")
    }
}


minecraft {
    mappings("official",minecraft_version)
    copyIdeResources = true

    // No access transformer and no mixins: this backend never touches a Minecraft class, so the
    // only run left is the dedicated server, which is the side this backend exists for.
    runs {
        create("server") {
            isClient = false
        }
        configureEach {
            workingDirectory = "run"
            mods {
                create(mod_id) {
                    source(sourceSets.main.get())
                }
            }
        }
    }
}

/** Kotlin travels inside the jar: no Kotlin language loader is involved, and the versions this jar
 *  targets have nobody else to provide a Kotlin new enough for classes compiled by 2.4. See tasks.jar. */
val bundledKotlin by configurations.creating

dependencies {
    minecraft("net.minecraftforge:forge:${minecraft_version}-${loader_version}")
    // Compiled against normally, and unpacked into the jar by tasks.jar: the framework's runtime
    // dependencies, which nobody else provides on the game versions this jar targets.
    listOf(
        "org.jetbrains.kotlin:kotlin-stdlib:$kotlin_version",
        "org.jetbrains.kotlinx:kotlinx-coroutines-core:$coroutines_version",
        "org.jetbrains.kotlinx:kotlinx-serialization-core:$serialization_version",
        "org.jetbrains.kotlinx:kotlinx-serialization-json:$serialization_version",
    ).forEach {
        implementation(it)
        bundledKotlin(it)
    }
    // Compiled against, deliberately NOT unpacked into the jar. Forge puts slf4j on the JPMS module
    // path from 1.17 on, and FML turns every mod jar into an automatic module exporting all of its
    // packages, so a copy of slf4j next to our own classes stops the game before any mod loads:
    //   java.lang.module.ResolutionException: Modules kotlinmcuibackend and org.slf4j export
    //   package org.slf4j.helpers to module forge
    // Every Forge that can load the core library already ships slf4j-api plus a binding (also from
    // 1.17 on, which is what the core library's `lowcodefml` requirement pins anyway), so there is
    // nothing left for a bundle to supply here. The Fabric side has no module layer and no slf4j of
    // its own on the older game versions, which is why its recipe does bundle this pair.
    listOf(
        "org.slf4j:slf4j-api:$slf4j_version",
        "org.slf4j:slf4j-jdk14:$slf4j_version",
    ).forEach {
        implementation(it)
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
        logger.lifecycle("KotlinMCUI: using the local build at ${jarFile.path}")
        implementation(files(jarFile.path))
        compileOnly(files(sourceFile.path))    } else {
        implementation("com.github.2894638479:KotlinMCUI:v$kotlinmcui_version")
    }
}

kotlin {
    jvmToolchain(toolkit_version.toInt())
    compilerOptions {
        jvmTarget.set(JvmTarget.valueOf("JVM_$java_version"))
        // The jar has to load on the Java 8 the old game versions run on, so the API surface is
        // checked against 1.8 rather than the toolchain that compiles it.
        freeCompilerArgs.add("-Xjdk-release=1.8")
    }
}

java {
    withSourcesJar()
    // Deliberately the toolchain, not java_version. This pair is what Gradle hands to *dependency
    // resolution* as the org.gradle.jvm.version attribute, and Forge 1.17+ publishes every one of
    // its modules as 17-only, so asking for 1.8 here makes them unresolvable. What this module
    // actually emits is pinned separately, by the Kotlin jvmTarget and -Xjdk-release above and by
    // javac's --release below, and that is what lets the one jar load on a Java 8 server.
    sourceCompatibility = JavaVersion.toVersion(toolkit_version)
    targetCompatibility = JavaVersion.toVersion(toolkit_version)
    toolchain.languageVersion.set(JavaLanguageVersion.of(toolkit_version.toInt()))
}
tasks.withType<JavaCompile>().configureEach {
    options.release.set(java_release)
}

// The Kotlin plugin derives the org.gradle.jvm.version used to *resolve* dependencies from
// jvmTarget, so a jvmTarget of 1.8 - which the emitted classes need - would ask Forge 1.17+ for
// Java 8 modules it never publishes. Only the consuming side is raised here; what comes out of the
// compiler is still Java 8, because that is decided by jvmTarget, -Xjdk-release and --release.
configurations.configureEach {
    if (isCanBeResolved) {
        attributes.attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, toolkit_version.toInt())
    }
}

val sourcesJar = tasks.named<Jar>("sourcesJar").get()
sourcesJar.exclude("META-INF/mods.toml")
sourcesJar.exclude("pack.mcmeta")
sourcesJar.from("LICENSE")

tasks.jar {
    from("LICENSE")
    // Self-contained Kotlin: the standard library is unpacked into the mod jar instead of being
    // required from a language-loader mod, because the versions this jar targets do not have one.
    // Every loader puts a mod's own jar on its classpath, so the classes are visible to this mod
    // and to the framework it loads.
    //
    // Read through `elements` rather than iterating the configuration directly: a Configuration is
    // an Iterable<File>, so the obvious `bundledKotlin.map { zipTree(it) }` resolves it right there
    // during configuration. ForgeGradle adds a content filter to a repository of its own in
    // afterEvaluate, and Gradle rejects that once any resolution has already observed it.
    from(bundledKotlin.elements.map { jars -> jars.map { zipTree(it.asFile) } }) {
        exclude("META-INF/MANIFEST.MF", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    finalizedBy("reobfJar")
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
    filesMatching("META-INF/mods.toml") { expand(map) }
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
    file = tasks.jar.get().archiveFile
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
        requires("kotlinmcui")
        minecraftVersionRange {
            start = "1.16.5"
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