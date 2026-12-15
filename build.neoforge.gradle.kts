import dev.kikugie.stonecutter.controller.task.StonecutterTaskMutexService

plugins {
    id("net.neoforged.moddev") version "2.0.148"
}

val modId = sc.properties["mod.id"]
val node = project.name
val modVersion = sc.properties["mod.version"]
version = "$modVersion+${sc.current.version}"
group = sc.properties["mod.group"]
base.archivesName = "$modId-neoforge"

val javaVersion = if (sc.current.parsed >= "26.1") 25 else 21

neoForge {
    version = sc.properties["deps.neo_loader"]
    // Nodes other than the active one build from Stonecutter's generated copy, so point at the processed file.
    accessTransformers.from(sc.process(rootProject.file("src/main/resources/META-INF/accesstransformer.cfg"), "build/processed-at.cfg"))

    mods {
        register(modId) {
            sourceSet(sourceSets.main.get())
        }
    }

    runs {
        register("client") {
            client()
            gameDirectory = rootProject.file("run/$node")
        }
        // Dev test client: auto-creates and joins a singleplayer world named "mcptest".
        register("testClient") {
            client()
            gameDirectory = rootProject.file("run-test/$node")
            // The smoke test gives the name of a new world, which is flat and peaceful.
            val smokeWorld = providers.gradleProperty("smokeWorld").orNull
            // The server test joins a server instead.
            val joinServer = providers.gradleProperty("joinServer").orNull
            if (joinServer != null) programArguments.addAll("--quickPlayMultiplayer", joinServer)
            else systemProperty("yamcmcp.devAutoWorld", smokeWorld ?: "mcptest")
            // The stage test wants a normal world instead, with the fixed seed.
            if (smokeWorld != null && providers.gradleProperty("smokeNormal").orNull == null) systemProperty("yamcmcp.devFlatWorld", "true")
            // Another seed than the usual one, for a stage test that wants another world.
            providers.gradleProperty("smokeSeed").orNull?.let { systemProperty("yamcmcp.devSeed", it) }
            programArguments.addAll("--width", "854", "--height", "480")
        }
    }
}

// FTB Quests, on the versions that have it: compiled against, never bundled (its code is All Rights Reserved).
// The test client only loads it with -PwithFtbQuests, so the usual runs stay without it.
val ftbQuests = runCatching { sc.properties["deps.ftb_quests"] }.getOrNull()
if (ftbQuests == null) sourceSets.main { java.exclude("dev/yamc/mcp/integration/ftbquests/**") }
else {
    repositories {
        maven("https://maven.ftb.dev/releases") { content { includeGroup("dev.ftb.mods") } }
        maven("https://maven.architectury.dev") { content { includeGroup("dev.architectury") } }
    }
    val architectury = runCatching { sc.properties["deps.architectury"] }.getOrNull()  // not needed from 26.1
    val ftb = listOfNotNull(
        "dev.ftb.mods:ftb-quests-neoforge:$ftbQuests",
        "dev.ftb.mods:ftb-library-neoforge:${sc.properties["deps.ftb_library"]}",
        "dev.ftb.mods:ftb-teams-neoforge:${sc.properties["deps.ftb_teams"]}",
        architectury?.let { "dev.architectury:architectury-neoforge:$it" },
    )
    dependencies {
        val configs = listOfNotNull("compileOnly", "runtimeOnly".takeIf { providers.gradleProperty("withFtbQuests").isPresent })
        for (c in configs) for (it in ftb) add(c, it) { (this as ExternalModuleDependency).isTransitive = false }
    }
}

dependencies {
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("com.google.code.gson:gson:2.10.1")
    testImplementation("com.mojang:brigadier:1.3.10")  // the game's command library, for CommandTreeTest
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(javaVersion)
}

tasks {
    test {
        useJUnitPlatform()
    }

    withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
    }

    processResources {
        val props = mapOf(
            "mod_id" to modId,
            "mod_name" to sc.properties["mod.name"],
            "mod_version" to modVersion,
            "mod_license" to sc.properties["mod.license"],
            "minecraft_version_range" to sc.properties["mod.mc_compat"],
            "neo_version_range" to sc.properties["deps.neo_compat"],
        )
        inputs.properties(props)
        filesMatching("META-INF/neoforge.mods.toml") { expand(props) }
        exclude("fabric.mod.json", "*.ct", "*.mixins.json")
    }

    named("createMinecraftArtifacts") {
        dependsOn("stonecutterGenerate")
        usesService(StonecutterTaskMutexService.create(gradle, name))
    }

    withType<Jar> {
        val suffix = "_$modId"
        from(rootProject.file("LICENSE")) { rename { it + suffix } }
    }

    register<Copy>("buildAndCollect") {
        group = "build"
        description = "Builds the jar and copies it to build/libs/<mod version>/ in the root project."
        from(jar.flatMap { it.archiveFile })
        into(rootProject.layout.buildDirectory.dir("libs/$modVersion"))
    }
}
