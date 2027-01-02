plugins {
    kotlin("jvm") version "2.3.0"
    id("com.gradleup.shadow") version "9.3.0"
    id("io.github.drownek.plugwright") version "2.0.4"
}

group = "ru.ruscrafting"
version = "0.3.47"
description = "Native team hub and Lands/EliteMobs bridge for justTeams"

repositories {
    mavenCentral()
    maven("https://repo.rus-crafting.ru/grocermc/") {
        content {
            includeGroup("ru.ruscrafting.arc")
            includeGroup("ru.ruscrafting.thirdparty")
        }
    }
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://jitpack.io")
}

java { toolchain { languageVersion.set(JavaLanguageVersion.of(25)) } }
kotlin { jvmToolchain(25) }

val integration = sourceSets.create("integrationTest") {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}
kotlin.target.compilations.getByName("integrationTest").associateWith(kotlin.target.compilations.getByName("main"))

dependencies {
    implementation(kotlin("stdlib"))
    implementation("ru.ruscrafting.arc:arc-core:2.7.117")
    implementation("ru.ruscrafting.arc:arc-core-logging:2.7.117")
    implementation("ru.ruscrafting.arc:arc-core-paper:2.7.117")
    implementation("ru.ruscrafting.arc:arc-core-redis:2.7.117") { isTransitive = false }
    implementation("ru.ruscrafting.arc:arc-core-menu:2.7.117")
    implementation("ru.ruscrafting.arc:arc-core-paper-menu:2.7.117")
    compileOnly("ru.ruscrafting.arc:arc-core-paper-api:2.7.117")
    compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    compileOnly("com.github.angeschossen:LandsAPI:7.25.4")
    compileOnly("ru.ruscrafting.thirdparty:elitemobs-api:10.1.1")
    compileOnly("ru.ruscrafting.arc:arc-ranks-api:0.1.3")
    compileOnly("ru.ruscrafting.arc:arc-dungeons-api:0.1.2")
    compileOnly("ru.ruscrafting.thirdparty:placeholderapi:2.11.5")
    compileOnly("net.luckperms:api:5.5")

    testImplementation(kotlin("test"))
    testImplementation("ru.ruscrafting.arc:arc-core-paper-testing:2.7.117")
    testImplementation("ru.ruscrafting.arc:arc-core-paper-api:2.7.117")
    testImplementation("io.mockk:mockk:1.14.7")
    testImplementation("com.github.angeschossen:LandsAPI:7.25.4")
    testImplementation("ru.ruscrafting.arc:arc-ranks-api:0.1.3")
    testImplementation("ru.ruscrafting.arc:arc-dungeons-api:0.1.2")
    testImplementation("ru.ruscrafting.thirdparty:placeholderapi:2.11.5")
    configurations["integrationTestImplementation"].extendsFrom(configurations["testImplementation"])
    configurations["integrationTestRuntimeOnly"].extendsFrom(configurations["testRuntimeOnly"])
    "integrationTestImplementation"("ru.ruscrafting.arc:arc-core-integration-testing:2.7.117")
    "integrationTestImplementation"("ru.ruscrafting.arc:arc-core-redis:2.7.117")
}

tasks {
    processResources {
        inputs.property("version", project.version)
        filesMatching("plugin.yml") { expand("version" to project.version) }
    }
    test { useJUnitPlatform() }
    register<Test>("integrationTest") {
        group = "verification"
        testClassesDirs = integration.output.classesDirs
        classpath = integration.runtimeClasspath
        useJUnitPlatform()
        shouldRunAfter(test)
    }
    jar { archiveClassifier.set("plain") }
    shadowJar {
        archiveClassifier.set("")
        mergeServiceFiles()
        exclude("org/slf4j/**")
        exclude("ru/arc/paper/api/**")
        exclude("ru/arc/dungeons/api/**")
        exclude("ru/arc/paper/sql/PaperSqlServiceProvider*.class")
        exclude("ru/arc/paper/sql/SharedPaperSqlService*.class")
        exclude("ru/arc/paper/redis/PaperRedisServiceProvider*.class")
        exclude("ru/arc/paper/redis/SharedPaperRedisService*.class")
        exclude("ru/arc/paper/metrics/PaperArcMetricsProvider*.class")
        exclude("ru/arc/paper/packet/PaperVisualPacketRuntime*.class")
        exclude("ru/arc/paper/display/PaperDisplayPassengerServiceProvider*.class")
        exclude("ru/arc/paper/scene/PaperSceneEntityInfoServiceProvider*.class")
        exclude("ru/arc/paper/scene/PaperSceneObservationServiceProvider*.class")
        exclude("ru/arc/paper/runtime/PaperNativeCleanupServiceProvider*.class")
    }
    check { dependsOn(shadowJar) }
}

plugwright {
    minecraftVersion.set("26.3")
    runDir.set(layout.buildDirectory.dir("plugwright"))
    testsDir.set(layout.buildDirectory.dir("paper-client/e2e"))
    downloadNode.set(true)
    nodeVersion.set("22.14.0")
    acceptEula.set(true)
    // Setting this list replaces Plugwright's defaults. Preserve Paperclip's patched server too.
    cleanExcludePatterns.set(listOf("server.jar", "cache", "libraries", "versions"))
    jvmArgs.set(listOf("-Xms512M", "-Xmx2G", "-XX:ActiveProcessorCount=2"))
    writeFiles {
        file("server.properties", projectDir.resolve("src/test/e2e/fixtures/server.properties"))
        for (provider in listOf("ArcCore", "PacketEvents", "PlaceholderAPI", "Vault", "JustTeams")) {
            file("plugins/$provider.jar", rootProject.file("build/paper-e2e/$provider.jar"))
        }
    }
}

tasks.named<me.drownek.plugwright.PlugwrightTestTask>("plugwrightTest") {
    serverJarPath.set(rootProject.file("build/paper-e2e/paper.jar").absolutePath)
}
