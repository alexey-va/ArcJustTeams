plugins {
    kotlin("jvm") version "2.3.0"
    id("com.gradleup.shadow") version "9.3.0"
}

group = "ru.ruscrafting"
version = "0.3.40"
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
    maven("https://repo.extendedclip.com/content/repositories/placeholderapi/")
}

java { toolchain { languageVersion.set(JavaLanguageVersion.of(25)) } }
kotlin { jvmToolchain(25) }

dependencies {
    implementation(kotlin("stdlib"))
    implementation("ru.ruscrafting.arc:arc-core:2.7.100")
    implementation("ru.ruscrafting.arc:arc-core-logging:2.7.100")
    implementation("ru.ruscrafting.arc:arc-core-paper:2.7.100")
    implementation("ru.ruscrafting.arc:arc-core-menu:2.7.100")
    implementation("ru.ruscrafting.arc:arc-core-paper-menu:2.7.100")
    compileOnly("ru.ruscrafting.arc:arc-core-paper-api:2.7.100")
    compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    compileOnly("com.github.angeschossen:LandsAPI:7.25.4")
    compileOnly("ru.ruscrafting.thirdparty:elitemobs-api:10.1.1")
    compileOnly("ru.ruscrafting.arc:arc-ranks-api:0.1.3")
    compileOnly("ru.ruscrafting.arc:arc-dungeons-api:0.1.2")
    compileOnly("me.clip:placeholderapi:2.11.5")

    testImplementation(kotlin("test"))
    testImplementation("ru.ruscrafting.arc:arc-core-paper-testing:2.7.100")
    testImplementation("ru.ruscrafting.arc:arc-core-paper-api:2.7.100")
    testImplementation("io.mockk:mockk:1.14.7")
    testImplementation("com.github.angeschossen:LandsAPI:7.25.4")
    testImplementation("ru.ruscrafting.arc:arc-ranks-api:0.1.3")
    testImplementation("ru.ruscrafting.arc:arc-dungeons-api:0.1.2")
    testImplementation("me.clip:placeholderapi:2.11.5")
}

tasks {
    processResources {
        inputs.property("version", project.version)
        filesMatching("plugin.yml") { expand("version" to project.version) }
    }
    test { useJUnitPlatform() }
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
