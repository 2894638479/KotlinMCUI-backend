import me.modmuss50.mpp.PublishModTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `maven-publish`
    id("net.minecraftforge.gradle")
    id("idea")
    id("org.spongepowered.mixin") version "0.7.+"
    kotlin("jvm")
    id("me.modmuss50.mod-publish-plugin") version "2.2.1"
}

/** Reads a value from `gradle.properties`, failing the build when it is missing. */
fun gradleProperty(name: String) = providers.gradleProperty(name).get()

val spi = gradleProperty("spi_version").toInt().also { require(it in 1 until Int.MAX_VALUE) }
val revision = gradleProperty("revision").toInt().also { require(it > 0) }
val versionLine = "1.0.0-alpha"
val mod_version = "$versionLine.$spi.$revision"
// Compile against the first Core revision; Forge accepts later fixes within the same SPI.
val kotlinmcui_version = "$versionLine.$spi.1"
val kotlinmcui_version_range = "[$kotlinmcui_version,$versionLine.${spi + 1})"

val githubMavenGroup = "com.github.2894638479"
val coreArtifact = "KotlinMCUI"
val coreMavenVersion = "v$kotlinmcui_version"

val maven_group = gradleProperty("maven_group")
val archives_base_name = gradleProperty("archives_base_name")
val license = gradleProperty("license")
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
val minecraft_version = gradleProperty("minecraft_version")
val minecraft_version_range = gradleProperty("minecraft_version_range")
val loader = gradleProperty("loader")
val loader_suffix = gradleProperty("loader_suffix")
val loader_version = gradleProperty("loader_version")
val loader_version_range = gradleProperty("loader_version_range")
val klf_version = gradleProperty("klf_version")

base.archivesName = archives_base_name

group = maven_group
version = listOf(mod_version,loader,loader_suffix,minecraft_version)
    .filter { it.isNotBlank() }
    .joinToString(separator = "+")
    .replace("neoforge","neo")

val branch = listOf(loader,loader_suffix)
    .filter { it.isNotBlank() }
    .joinToString(separator = "+")
    .plus("-$minecraft_version")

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
    accessTransformer(file("src/main/resources/META-INF/accesstransformer.cfg"))

    runs {
        create("client") {
            isClient = true
        }
        configureEach {
            workingDirectory = "run"
            args += "-mixin.config=kotlinmcuibackend.mixin.json"
            mods {
                create(mod_id) {
                    source(sourceSets.main.get())
                }
            }
        }
    }
}

mixin {
    add(sourceSets.main.get(), "${mod_id}.refmap.json")
    config("${mod_id}.mixin.json")
}

dependencies {
    minecraft("net.minecraftforge:forge:${minecraft_version}-${loader_version}")
    annotationProcessor("org.spongepowered:mixin:0.8.5:processor")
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
        compileOnly(files(sourceFile.path))
        // The plain Core jar lacks Maven metadata for the coroutine API used by Utils.
        compileOnly("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    } else {
        logger.lifecycle("KotlinMCUI: no sibling core checkout, using JitPack v$kotlinmcui_version")
        implementation("$githubMavenGroup:$coreArtifact:$coreMavenVersion")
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
    toolchain.languageVersion.set(JavaLanguageVersion.of(toolkit_version.toInt()))
}
tasks.withType<JavaCompile>().configureEach {
    options.release.set(java_version.toInt())
}

val sourcesJar = tasks.named<Jar>("sourcesJar").get()
sourcesJar.exclude("META-INF/mods.toml")
sourcesJar.exclude("pack.mcmeta")
sourcesJar.from("LICENSE")

tasks.jar {
    from("LICENSE")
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
        "klf_version" to klf_version,
    )
    inputs.properties(map)
    filesMatching("META-INF/mods.toml") { expand(map) }
    filesMatching("pack.mcmeta") { expand(map) }
}

// The Maven version and the release tag identify the same SRG build.
val versionTag = "v$version".replace('+','-')
// Modrinth limits version_number to 32 characters. Keep the full loader name everywhere else.
val modrinthVersion = version.toString().replace("+forge+", "+fg+")

publishing {
    publications.create<MavenPublication>("mavenJava") {
        groupId = githubMavenGroup
        artifactId = archives_base_name
        version = versionTag
        artifact(tasks.jar) { builtBy(providers.provider { tasks.getByName("reobfJar") }) }
        artifact(sourcesJar)
        pom {
            name.set(mod_name)
            description.set(mod_description)
            url.set(mod_github)
            // Consumers supply Core separately, without applying fg.deobf to the plain Core jar.
            withXml {
                val dependency = asNode().appendNode("dependencies").appendNode("dependency")
                dependency.appendNode("groupId", githubMavenGroup)
                dependency.appendNode("artifactId", coreArtifact)
                dependency.appendNode("version", coreMavenVersion)
                dependency.appendNode("scope", "provided")
            }
        }
    }
}

val changelogText = file("CHANGELOG.md").readText().replace("\r\n", "\n")
    .substringAfter("## $versionTag\n", "").substringBefore("\n## ").trim()

val assertReleaseTag = tasks.register("assertReleaseTag") {
    group = "publishing"
    description = "Fails unless the tag being built is the version this branch builds."
    doLast {
        val ref = providers.environmentVariable("GITHUB_REF").orNull
        check(ref == "refs/tags/$versionTag") {
            "expected refs/tags/$versionTag to publish this build, got ${ref ?: "no ref"}"
        }
        check(modrinthVersion.length <= 32) { "Modrinth version_number exceeds 32 characters: $modrinthVersion" }
        check(changelogText.isNotBlank()) { "missing release notes for $versionTag" }
    }
}

tasks.withType<PublishModTask>().configureEach {
    dependsOn(assertReleaseTag, "reobfJar", sourcesJar)
}

publishMods {
    file = tasks.jar.get().archiveFile
    additionalFiles.from(sourcesJar)
    changelog = changelogText
    type = when {
        mod_version.contains("SNAPSHOT",true) -> ALPHA
        mod_version.contains("alpha",true) -> ALPHA
        mod_version.contains("beta",true) -> BETA
        else -> STABLE
    }
    displayName = "$branch-$mod_version"
    modLoaders.add(loader)

    modrinth {
        version = modrinthVersion
        environment = CLIENT_ONLY
        accessToken = providers.environmentVariable("MODRINTH_TOKEN")
        projectId = "FjVgWB2Y"
        requires("kotlin-lang-forge", "preloading-tricks", "kotlinmcui")
        minecraftVersionRange {
            start = minecraft_version
            end = minecraft_version
        }
    }
    curseforge {
        accessToken = providers.environmentVariable("CURSEFORGE_TOKEN")
        projectId = "1460645"
        requires("kotlinlangforge", "preloading-tricks", "kotlinmcui")
        client = true
        server = false
        minecraftVersionRange {
            start = minecraft_version
            end = minecraft_version
        }
    }
    github {
        accessToken = providers.environmentVariable("GITHUB_TOKEN")
        repository = "2894638479/KotlinMCUI-backend"
        commitish = providers.environmentVariable("GITHUB_SHA").orNull ?: branch
        tagName = versionTag
    }
}
// Mixin's annotation processor produces the refmap that maps the names used in the mixins to the
// runtime names - Forge 1.20.1 runs on SRG names, so without it the GUI redirect fails in production
// ("No refMap loaded"). The processor is wired here explicitly and the file is packaged, because the
// mixin plugin's own wiring did not produce it in this Kotlin + Java project.
tasks.named<JavaCompile>("compileJava") {
    // MixinGradle deletes the refmap and SRG mappings before compilation. On a classpath-only
    // change incremental javac may skip both mixins, leaving neither file for reobfJar.
    options.isIncremental = false
    options.compilerArgs.addAll(listOf(
        "-AoutRefMapFile=${layout.buildDirectory.get().asFile}/kotlinmcuibackend.refmap.json",
        "-AdefaultObfuscationEnv=searge",
    ))
}

tasks.named<Jar>("jar") {
    from(layout.buildDirectory.file("kotlinmcuibackend.refmap.json"))
}
