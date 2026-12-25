import me.modmuss50.mpp.PublishModTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("fabric-loom")
    kotlin("jvm")
    id("me.modmuss50.mod-publish-plugin") version "2.2.1"
    `maven-publish`
}

/** Reads a value from `gradle.properties`, failing the build when it is missing. */
fun gradleProperty(name: String) = providers.gradleProperty(name).get()

val maven_group = gradleProperty("maven_group")
val archives_base_name = gradleProperty("archives_base_name")
val license = gradleProperty("license")
val spi = gradleProperty("spi_version").toInt().also { require(it in 1 until Int.MAX_VALUE) }
val revision = gradleProperty("revision").toInt().also { require(it > 0) }
val versionLine = "1.0.0-alpha"
val mod_version = "$versionLine.$spi.$revision"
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
val slf4j_version = gradleProperty("slf4j_version")
val java_version = gradleProperty("java_version")
val toolkit_version = gradleProperty("toolkit_version")
val kotlinmcui_version = "$versionLine.$spi.1"
val kotlinmcui_version_range = ">=$kotlinmcui_version <$versionLine.${spi + 1}"
val minecraft_version = gradleProperty("minecraft_version")
val loader = gradleProperty("loader")
val loader_version = gradleProperty("loader_version")
val loader_version_range = gradleProperty("loader_version_range")
val fabric_kotlin_version = gradleProperty("fabric_kotlin_version")
val githubMavenGroup = "com.github.2894638479"
val coreArtifact = "KotlinMCUI"
val coreMavenVersion = "v$kotlinmcui_version"

base.archivesName = archives_base_name

group = maven_group
// One headless jar for both verified server versions.
version = listOf(mod_version, "headless", loader).joinToString(separator = "+")
val testedVersions = listOf(minecraft_version, "26.2")

repositories {
    mavenCentral()
    maven("https://maven.fabricmc.net/")
    maven("https://jitpack.io")
}

loom {
    // No access widener and no mixins: this backend never touches a Minecraft class.
    // There is deliberately no preview run configuration. The preview is driven by the JVM property
    // -Dkotlinmcui.preview=<page reference> (-Dkotlinmcui.preview.capture=true adds the screenshot
    // and the quit), and the plain runClient already carries it because the JVM reads
    // JAVA_TOOL_OPTIONS itself and the game's JVM inherits it:
    //
    //   JAVA_TOOL_OPTIONS="-Dkotlinmcui.preview=<reference>" ./gradlew runClient
    //
    // No build-script support, and the same command works for anyone depending on the framework.
}

configurations.all {
    resolutionStrategy {
        cacheChangingModulesFor(0, "seconds")
    }
}

/** Only slf4j travels inside the jar; the Kotlin runtime comes from the language loader. See
 *  tasks.jar. */
val bundledRuntime = configurations.create("bundledRuntime")

dependencies {
    minecraft("com.mojang:minecraft:$minecraft_version")
    mappings(loom.officialMojangMappings())
    modImplementation("net.fabricmc:fabric-loader:$loader_version")
    // FLK supplies Kotlin, coroutines and serialization.
    modImplementation("net.fabricmc:fabric-language-kotlin:$fabric_kotlin_version")
    // slf4j is the one runtime piece neither the loader nor the language loader brings, and the game
    // only started shipping it around 1.17: on 1.14 and 1.16 the framework's logger cannot even
    // initialise without it. The pair is about fifty kilobytes, and a bundled copy is harmless on
    // Fabric - the whole 1.14 to 26.3 range was run with it before this.
    listOf(
        "org.slf4j:slf4j-api:$slf4j_version",
        "org.slf4j:slf4j-jdk14:$slf4j_version",
    ).forEach {
        implementation(it)
        bundledRuntime(it)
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
        // Being present is not the same as being the same build: the core compiles `jar` and
        // `sourcesJar` independently, so a rename can reach the main jar while the sources jar still
        // describes the old API. A real mismatch is hours apart; a normal rebuild is milliseconds
        // apart, and Gradle does not order the two tasks, which is what the slack is for: without it
        // this check would fire on a perfectly good build.
        val sourcesOlderBy = jarFile.lastModified() - sourceFile.lastModified()
        check(sourcesOlderBy <= 5_000L) {
            "the sibling core's sources jar is older than its main jar by ${sourcesOlderBy / 1000}s: " +
                "run `./gradlew sourcesJar` in ../kotlinmcui (${sourceFile.name} predates ${jarFile.name})"
        }
        implementation(files(jarFile.path))
        compileOnly(files(sourceFile.path))
    } else {
        implementation("$githubMavenGroup:$coreArtifact:$coreMavenVersion")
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
    sourceCompatibility = JavaVersion.valueOf("VERSION_$java_version")
    targetCompatibility = JavaVersion.valueOf("VERSION_$java_version")
}

val sourcesJar = tasks.named<Jar>("sourcesJar").get()
sourcesJar.exclude("fabric.mod.json")
sourcesJar.from("LICENSE")

tasks.jar {
    from("LICENSE")
    // Unpacked, not nested: the old game versions have no slf4j of their own, and every loader puts
    // a mod's own jar on its classpath, so the classes are visible to this mod and to the framework
    // it loads.
    from(bundledRuntime.map { zipTree(it) }) {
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
        "loader" to loader,
        "loader_version" to loader_version,
        "loader_version_range" to loader_version_range,
        "fabric_kotlin_version" to fabric_kotlin_version,
    )
    inputs.properties(map)
    filesMatching("fabric.mod.json") { expand(map) }
}

val versionTag = "v$version".replace('+','-')

publishing {
    publications.create<MavenPublication>("mavenJava") {
        groupId = githubMavenGroup
        artifactId = archives_base_name
        version = versionTag
        artifact(tasks.remapJar)
        artifact(tasks.remapSourcesJar)
        pom {
            name.set(mod_name)
            description.set(mod_description)
            url.set(mod_github)
            // Consumers declare Core directly so Loom does not remap it a second time.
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
        check(changelogText.isNotBlank()) { "missing release notes for $versionTag" }
        check(project.version.toString().length <= 32) { "Modrinth version number is too long" }
    }
}

tasks.withType<PublishModTask>().configureEach {
    dependsOn(assertReleaseTag)
}

publishMods {
    file = tasks.remapJar.get().archiveFile
    additionalFiles.from(tasks.remapSourcesJar)
    changelog = changelogText
    type = when {
        mod_version.contains("SNAPSHOT",true) -> ALPHA
        mod_version.contains("alpha",true) -> ALPHA
        mod_version.contains("beta",true) -> BETA
        else -> STABLE
    }
    displayName = "Headless Fabric · Server · No UI · $mod_version"
    modLoaders.add(loader)

    modrinth {
        accessToken = providers.environmentVariable("MODRINTH_TOKEN")
        projectId = "FjVgWB2Y"
        environment = DEDICATED_SERVER_ONLY
        requires("fabric-language-kotlin","kotlinmcui")
        minecraftVersions.addAll(testedVersions)
    }
    curseforge {
        accessToken = providers.environmentVariable("CURSEFORGE_TOKEN")
        projectId = "1460645"
        requires("fabric-language-kotlin","kotlinmcui")
        client = false
        server = true
        minecraftVersions.addAll(testedVersions)
    }
    github {
        accessToken = providers.environmentVariable("GITHUB_TOKEN")
        repository = "2894638479/KotlinMCUI-backend"
        commitish = providers.environmentVariable("GITHUB_SHA").orNull ?: "headless-fabric"
        tagName = versionTag
    }
}
