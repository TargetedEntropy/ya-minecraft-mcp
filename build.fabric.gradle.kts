plugins {
    id("dev.kikugie.loom-back-compat")
}

val modId = sc.properties["mod.id"]
val modVersion = sc.properties["mod.version"]
version = "$modVersion+${sc.current.version}"
base.archivesName = "$modId-fabric"

val javaVersion = if (sc.current.parsed >= "26.1") 25 else 21

dependencies {
    /** Only the Fabric API modules the mod uses (faster setup than the whole API). */
    fun fapi(vararg modules: String) {
        for (it in modules) modImplementation(fabricApi.module(it, sc.properties["deps.fabric_api"]))
    }

    minecraft("com.mojang:minecraft:${sc.current.version}")
    loomx.applyMojangMappings()
    modImplementation("net.fabricmc:fabric-loader:${sc.properties["deps.fabric_loader"]}")
    fapi(
        "fabric-api-base", "fabric-lifecycle-events-v1", "fabric-message-api-v1", "fabric-networking-api-v1",
        "fabric-rendering-v1", "fabric-command-api-v2", "fabric-recipe-api-v1",
        // Optional at runtime (capabilities_at checks it is loaded): block item/fluid storages.
        "fabric-transfer-api-v1", "fabric-api-lookup-api-v1",
    )

    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("com.google.code.gson:gson:2.10.1")
}

// FTB Quests, on the versions that have it: compiled against (remapped by Loom), never bundled (its code is All Rights
// Reserved). The test client only loads it with -PwithFtbQuests, so the usual runs stay without it.
val ftbQuests = runCatching { sc.properties["deps.ftb_quests"] }.getOrNull()
if (ftbQuests == null) sourceSets.main { java.exclude("dev/yamc/mcp/integration/ftbquests/**") }
else {
    repositories {
        maven("https://maven.ftb.dev/releases") { content { includeGroup("dev.ftb.mods") } }
        maven("https://maven.architectury.dev") { content { includeGroup("dev.architectury") } }
    }
    val architectury = runCatching { sc.properties["deps.architectury"] }.getOrNull()  // not needed from 26.1
    val ftb = listOfNotNull(
        "dev.ftb.mods:ftb-quests-fabric:$ftbQuests",
        "dev.ftb.mods:ftb-library-fabric:${sc.properties["deps.ftb_library"]}",
        "dev.ftb.mods:ftb-teams-fabric:${sc.properties["deps.ftb_teams"]}",
        architectury?.let { "dev.architectury:architectury-fabric:$it" },
    )
    val run = providers.gradleProperty("withFtbQuests").isPresent
    dependencies {
        for (c in listOfNotNull("modCompileOnly", "modRuntimeOnly".takeIf { run }))
            for (it in ftb) add(c, it) { (this as ExternalModuleDependency).isTransitive = false }
        // Loom remaps these jars once for both uses: Architectury's reload listeners only remap right with this module.
        modCompileOnly(fabricApi.module("fabric-resource-loader-v0", sc.properties["deps.fabric_api"]))
        // To run, FTB's mods need the whole Fabric API and Team Reborn Energy.
        if (run) {
            modRuntimeOnly("net.fabricmc.fabric-api:fabric-api:${sc.properties["deps.fabric_api"]}")
            modRuntimeOnly("teamreborn:energy:${sc.properties["deps.tr_energy"]}") { isTransitive = false }
            runtimeOnly("de.marhali:json5-java:3.0.0")  // FTB Library from 1.21.11; NeoForge's jar bundles it
        }
    }
}

loom {
    fabricModJsonPath = rootProject.file("src/main/resources/fabric.mod.json")
    accessWidenerPath = sc.process(rootProject.file("src/main/resources/yamcmcp.ct"), "build/processed.ct")

    runConfigs.all {
        ideConfigGenerated(false)
    }
    runs {
        named("client") {
            runDir("../../run/${project.name}")
        }
        // Dev test client: auto-creates and joins a singleplayer world named "mcptest".
        register("testClient") {
            client()
            runDir("../../run-test/${project.name}")
            // The smoke test gives the name of a new world, which is flat and peaceful.
            val smokeWorld = providers.gradleProperty("smokeWorld").orNull
            // The server test joins a server instead, with the name that NeoForge's dev client has.
            val joinServer = providers.gradleProperty("joinServer").orNull
            if (joinServer != null) programArgs("--quickPlayMultiplayer", joinServer, "--username", "Dev")
            else vmArg("-Dyamcmcp.devAutoWorld=${smokeWorld ?: "mcptest"}")
            // The stage test wants a normal world instead, with the fixed seed.
            if (smokeWorld != null && providers.gradleProperty("smokeNormal").orNull == null) vmArg("-Dyamcmcp.devFlatWorld=true")
            // Another seed than the usual one, for a stage test that wants another world.
            providers.gradleProperty("smokeSeed").orNull?.let { vmArg("-Dyamcmcp.devSeed=$it") }
            programArgs("--width", "854", "--height", "480")
        }
    }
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
            "id" to modId,
            "name" to sc.properties["mod.name"],
            "version" to modVersion,
            "license" to sc.properties["mod.license"],
            "minecraft" to sc.properties["mod.mc_compat"],
            "loader" to sc.properties["deps.fabric_loader"],
            "java" to "JAVA_$javaVersion",
            "javamin" to javaVersion.toString(),
        )
        inputs.properties(props)
        filesMatching(listOf("fabric.mod.json", "*.mixins.json")) { expand(props) }
        exclude("META-INF/neoforge.mods.toml", "META-INF/accesstransformer.cfg")
    }

    withType<Jar> {
        val suffix = "_$modId"
        from(rootProject.file("LICENSE")) { rename { it + suffix } }
    }

    register<Copy>("buildAndCollect") {
        group = "build"
        description = "Builds the jar and copies it to build/libs/<mod version>/ in the root project."
        from(loomx.modJar.flatMap { it.archiveFile })
        into(rootProject.layout.buildDirectory.dir("libs/$modVersion"))
    }
}
