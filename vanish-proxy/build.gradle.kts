plugins {
    java
    id("com.gradleup.shadow")
}

group = rootProject.group
version = rootProject.version
base.archivesName.set("EssentialsDX-Vanish-Proxy")

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.codemc.io/repository/maven-releases/") {
        content { includeGroup("com.github.retrooper") }
    }
}

dependencies {
    compileOnly("com.velocitypowered:velocity-api:3.5.0-SNAPSHOT") { isTransitive = false }
    compileOnly("com.google.inject:guice:7.0.0")
    compileOnly("org.slf4j:slf4j-api:2.0.17")
    compileOnly("net.kyori:adventure-api:4.26.1")
    val packetEventsJar = providers.gradleProperty("edxPacketEventsJar").orNull
    if (packetEventsJar != null) {
        compileOnly(files(packetEventsJar))
    } else {
        compileOnly("com.github.retrooper:packetevents-api:2.15.1") { isTransitive = false }
    }
    implementation("org.postgresql:postgresql:42.7.14")
}

java.toolchain.languageVersion.set(JavaLanguageVersion.of(21))
tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
}
tasks.processResources {
    inputs.property("version", project.version)
    filesMatching("velocity-plugin.json") { expand("version" to project.version) }
    from(rootProject.file("LICENSE")) { into("META-INF") }
    from(rootProject.file("NOTICE")) { into("META-INF") }
}
tasks.shadowJar {
    archiveClassifier.set("")
    relocate("org.postgresql", "com.dravorax.essentialsdx.vanishproxy.lib.postgresql")
    mergeServiceFiles()
}
tasks.jar { archiveClassifier.set("unshaded") }
tasks.assemble { dependsOn(tasks.shadowJar) }
