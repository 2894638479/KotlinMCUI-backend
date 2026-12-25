import me.modmuss50.mpp.PublishModTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `maven-publish`
    id("net.minecraftforge.gradle")
    id("idea")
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
val coroutines_version = gradleProperty("coroutines_version")
val serialization_version = gradleProperty("serialization_version")
val java_version = gradleProperty("java_version")
val toolkit_version = gradleProperty("toolkit_version")
val minecraft_version = gradleProperty("minecraft_version")
val minecraft_version_range = gradleProperty("minecraft_version_range")
val loader = gradleProperty("loader")
val loader_version = gradleProperty("loader_version")
val loader_version_range = gradleProperty("loader_version_range")

base.archivesName = archives_base_name

group = maven_group
// Headless artifacts use the loader name; supported game versions are pinned in mods.toml.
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

// The dedicated server has no Kotlin language adapter. Package exactly these JVM libraries;
// Forge provides SLF4J, and a second exported copy would conflict on its module path.
val bundledKotlin by configurations.creating {
    isTransitive = false
}

dependencies {
    minecraft("net.minecraftforge:forge:${minecraft_version}-${loader_version}")
    listOf(
        "org.jetbrains.kotlin:kotlin-stdlib:$kotlin_version",
        "org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:$coroutines_version",
        "org.jetbrains.kotlinx:kotlinx-serialization-core-jvm:$serialization_version",
        "org.jetbrains.kotlinx:kotlinx-serialization-json-jvm:$serialization_version",
    ).forEach {
        implementation(it)
        bundledKotlin(it)
    }
    implementation("$githubMavenGroup:$coreArtifact:$coreMavenVersion")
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
    // Read through `elements` rather than iterating the configuration directly: a Configuration is
    // an Iterable<File>, so the obvious `bundledKotlin.map { zipTree(it) }` resolves it right there
    // during configuration. ForgeGradle adds a content filter to a repository of its own in
    // afterEvaluate, and Gradle rejects that once any resolution has already observed it.
    from(bundledKotlin.elements.map { jars -> jars.map { zipTree(it.asFile) } }) {
        exclude("module-info.class", "META-INF/versions/**/module-info.class", "META-INF/MANIFEST.MF", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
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

// The Maven version and the release tag identify the same SRG build.
val versionTag = "v$version".replace('+','-')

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
        check(project.version.toString().length <= 32) { "Modrinth version_number exceeds 32 characters: ${project.version}" }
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
        environment = DEDICATED_SERVER_ONLY
        accessToken = providers.environmentVariable("MODRINTH_TOKEN")
        projectId = "FjVgWB2Y"
        requires("kotlinmcui")
        minecraftVersionRange {
            start = minecraft_version
            end = minecraft_version
        }
    }
    curseforge {
        accessToken = providers.environmentVariable("CURSEFORGE_TOKEN")
        projectId = "1460645"
        requires("kotlinmcui")
        client = false
        server = true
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
