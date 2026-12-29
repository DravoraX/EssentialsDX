import com.dravorax.build.ProtectStrings
import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import java.util.zip.ZipFile

plugins {
    `java-library`
    jacoco
    id("com.gradleup.shadow") version "9.6.1"
}

group = "com.dravorax"
version = "0.4.35"
val essentialsDxVersion = version.toString()
val obfuscator by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

providers.gradleProperty("essentialsdxBuildDir").orNull?.let {
    layout.buildDirectory.set(file(it))
}

repositories {
    mavenCentral()
    maven("https://hub.spigotmc.org/nexus/content/repositories/snapshots/") {
        name = "spigotmc"
        content { includeGroup("org.spigotmc") }
    }
    maven("https://repo.extendedclip.com/releases/") {
        name = "placeholderapi"
        content { includeGroup("me.clip") }
    }
    maven("https://repo.codemc.io/repository/creatorfromhell/") {
        name = "vaultUnlocked"
        content { includeGroup("net.milkbowl.vault") }
    }
    maven("https://repo.codemc.io/repository/maven-releases/") {
        name = "packetEvents"
        content { includeGroup("com.github.retrooper") }
    }
}

dependencies {
    // Build tool only: never included in the plugin runtime or shaded libraries.
    obfuscator("com.guardsquare:proguard-base:7.10.0")
    compileOnly("org.spigotmc:spigot-api:1.21.11-R0.2-SNAPSHOT")
    compileOnly("me.clip:placeholderapi:2.12.3")
    compileOnly("net.milkbowl.vault:VaultUnlockedAPI:2.20")
    compileOnly("net.luckperms:api:5.4")
    val packetEventsJar = providers.gradleProperty("edxPacketEventsSpigotJar").orNull
    if (packetEventsJar != null) {
        compileOnly(files(packetEventsJar))
    } else {
        compileOnly("com.github.retrooper:packetevents-spigot:2.15.1")
    }
    // Private development SDK only. Runtime classes belong to MultiRegionDX.
    compileOnly(files("libs/MultiRegionDX-API-1.5.jar"))
    testImplementation(files("libs/MultiRegionDX-API-1.5.jar"))

    implementation("net.kyori:adventure-platform-bukkit:4.4.1")
    implementation("net.kyori:adventure-text-minimessage:4.21.0")
    implementation("org.xerial:sqlite-jdbc:3.54.1.0")
    implementation("org.postgresql:postgresql:42.7.14")
    implementation("com.zaxxer:HikariCP:7.0.2")

    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.mockito:mockito-core:5.20.0")
    testImplementation("net.luckperms:api:5.4")
    testImplementation("net.milkbowl.vault:VaultUnlockedAPI:2.20")
    testImplementation("org.spigotmc:spigot-api:1.21.11-R0.2-SNAPSHOT")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
    withSourcesJar()
    withJavadocJar()
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-processing"))
}

tasks.withType<Javadoc>().configureEach {
    // Keep generated reference docs useful while internal implementation classes
    // remain intentionally documented in the authored architecture/API guides.
    (options as StandardJavadocDocletOptions).addStringOption("Xdoclint:none", "-quiet")
}

tasks.processResources {
    inputs.property("pluginVersion", essentialsDxVersion)
    filteringCharset = "UTF-8"
    from("LICENSE") { into("META-INF") }
    from("NOTICE") { into("META-INF") }
    from("THIRD_PARTY_NOTICES.md") { into("META-INF") }
    filesMatching("plugin.yml") {
        expand("version" to essentialsDxVersion)
    }
}

tasks.test {
    systemProperty("edx.test.classpath", sourceSets.test.get().runtimeClasspath.asPath)
    useJUnitPlatform()
    // Bound the lifetime of instrumentation-heavy workers across the full suite.
    // Keep memory predictable on development machines instead of growing one JVM.
    maxHeapSize = "1g"
    maxParallelForks = 1
    forkEvery = 8
    finalizedBy(tasks.jacocoTestReport)
    testLogging { events("passed", "skipped", "failed") }
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

tasks.withType<ShadowJar>().configureEach {
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    // Paper exposes parts of Kyori through its parent classloader. Relocate the
    // complete namespace so Adventure's option schemas and serializers cannot
    // collide with the server's independently loaded versions.
    relocate("net.kyori", "com.dravorax.essentialsdx.lib.kyori")
    relocate("com.zaxxer.hikari", "com.dravorax.essentialsdx.lib.hikari")
    mergeServiceFiles()
    // Preserve every dependency's license text without duplicate ZIP entries.
    // Paper's plugin remapper rejects duplicate paths before the plugin can load.
    append("META-INF/LICENSE", "\n\n----- NEXT BUNDLED LICENSE -----\n\n")
    append("META-INF/LICENSE.txt", "\n\n----- NEXT BUNDLED LICENSE -----\n\n")
}
tasks.shadowJar { archiveClassifier.set("") }

// Transform plugin-owned unshaded classes, then add untouched runtime libraries.
val privateObfuscation = layout.buildDirectory.dir("private/obfuscation")
val obfuscatedClasses = privateObfuscation.map { it.file("plugin-classes.jar") }
val obfuscationMapping = privateObfuscation.map { it.file("mapping.txt") }
val obfuscationRules = layout.projectDirectory.file("config/obfuscation.pro")
val obfuscationJava = javaToolchains.launcherFor {
    languageVersion.set(JavaLanguageVersion.of(21))
}
val obfuscatePlugin by tasks.registering(JavaExec::class) {
    group = "build"
    description = "Rename internal bytecode; mapping stays in build/private (not a decompilation lock)."
    dependsOn(tasks.jar)
    javaLauncher.set(obfuscationJava)
    classpath = obfuscator
    mainClass.set("proguard.ProGuard")
    maxHeapSize = "1g"
    inputs.file(tasks.jar.flatMap { it.archiveFile })
    inputs.file(obfuscationRules)
    inputs.files(configurations.compileClasspath)
    inputs.property("jdk", obfuscationJava.map { it.metadata.installationPath.asFile.absolutePath })
    outputs.files(obfuscatedClasses, obfuscationMapping)
    doFirst {
        privateObfuscation.get().asFile.mkdirs()
        val arguments = mutableListOf(
            "-include", obfuscationRules.asFile.absolutePath,
            "-injars", tasks.jar.get().archiveFile.get().asFile.absolutePath,
            "-outjars", obfuscatedClasses.get().asFile.absolutePath,
            "-printmapping", obfuscationMapping.get().asFile.absolutePath
        )
        configurations.compileClasspath.get().files.sortedBy { it.absolutePath }.forEach {
            arguments.addAll(listOf("-libraryjars", it.absolutePath))
        }
        val modules = obfuscationJava.get().metadata.installationPath.dir("jmods").asFile
        check(modules.isDirectory) { "Obfuscation requires a full Java 21 JDK (jmods directory)." }
        modules.listFiles { file -> file.extension == "jmod" }!!.sortedBy { it.name }.forEach {
            arguments.addAll(listOf("-libraryjars", "${it.absolutePath}(!**.jar;!module-info.class)"))
        }
        setArgs(arguments)
    }
}
val protectPluginStrings by tasks.registering(ProtectStrings::class) {
    dependsOn(obfuscatePlugin)
    inputJar.set(obfuscatedClasses)
    outputJar.set(privateObfuscation.map { it.file("plugin-protected-strings.jar") })
    decoderClass.set("com/dravorax/essentialsdx/internal/ProtectedStrings")
    ownNamespace.set("com/dravorax/essentialsdx/")
}
val protectedPluginClasses = protectPluginStrings.flatMap { it.outputJar }

val obfuscatedJar by tasks.registering(ShadowJar::class) {
    group = "build"
    description = "Build the protected Standalone runtime JAR."
    from(protectedPluginClasses.map { zipTree(it.asFile) })
    configurations = listOf(project.configurations.runtimeClasspath.get())
    // Shadow's default task excludes dependency JPMS descriptors; custom tasks
    // need the same rule. A shaded Bukkit plugin is not a named JPMS module.
    exclude("module-info.class", "META-INF/versions/**/module-info.class")
    destinationDirectory.set(layout.buildDirectory.dir("private-release"))
    archiveClassifier.set("obfuscated")
    manifest.attributes["EssentialsDX-Protection"] = "ProGuard + string constants"
}

// The worker variant has a hard dependency and a separate, deliberately gated
// entry point. It never starts standalone repositories on an authoritative worker.
val regionalDescriptor by tasks.registering(Copy::class) {
    inputs.property("pluginVersion", essentialsDxVersion)
    from("src/regional/resources/plugin.yml")
    into(layout.buildDirectory.dir("regional-descriptor"))
    expand("version" to essentialsDxVersion)
    filteringCharset = "UTF-8"
}
val regionalJar by tasks.registering(ShadowJar::class) {
    group = "build"
    from(protectedPluginClasses.map { zipTree(it.asFile) }) { exclude("plugin.yml") }
    from(regionalDescriptor)
    configurations = listOf(project.configurations.runtimeClasspath.get())
    exclude("module-info.class", "META-INF/versions/**/module-info.class")
    destinationDirectory.set(layout.buildDirectory.dir("private-release"))
    archiveClassifier.set("regional")
    manifest.attributes["EssentialsDX-Protection"] = "ProGuard + string constants"
}
tasks.register("verifyRegionalJar") {
    group = "verification"
    dependsOn(regionalJar)
    doLast {
        ZipFile(regionalJar.get().archiveFile.get().asFile).use { jar ->
            val entries = jar.entries().asSequence().map { it.name }.toList()
            check(entries.distinct().size == entries.size)
            check(jar.getEntry("com/dravorax/essentialsdx/internal/ProtectedStrings.class") != null)
            listOf("LICENSE", "NOTICE", "THIRD_PARTY_NOTICES.md").forEach {
                check(jar.getEntry("META-INF/$it") != null) { "Missing licence resource: $it" }
            }
            check(entries.none { it.startsWith("com/dravora/multiregion/") || it.endsWith(".java") || it.endsWith("mapping.txt") })
            val descriptor = jar.getInputStream(jar.getEntry("plugin.yml")).bufferedReader().use { it.readText() }
            val declaredVersion = descriptor.lineSequence().firstOrNull { it.startsWith("version:") }
                ?.substringAfter(":")?.trim()?.removeSurrounding("'")?.removeSurrounding("\"")
            check(declaredVersion == essentialsDxVersion) {
                "Regional plugin.yml version $declaredVersion does not match $essentialsDxVersion."
            }
            check(descriptor.contains("depend: [MultiRegionDX]"))
            check(descriptor.contains("softdepend: [LuckPerms, PlaceholderAPI, packetevents]"))
            check(entries.none { it.startsWith("com/github/retrooper/") || it.startsWith("io/github/retrooper/") })
            check(descriptor.contains("main: com.dravorax.essentialsdx.regional.RegionalEssentialsDxPlugin"))
            check(jar.getEntry("com/dravorax/essentialsdx/regional/RegionalEssentialsDxPlugin.class") != null)
        }
    }
}
tasks.register("verifyObfuscatedJar") {
    group = "verification"
    description = "Check renamed implementation, stable entry points, resources and absence of source/mapping files."
    dependsOn(obfuscatedJar, tasks.shadowJar)
    inputs.file(obfuscatedJar.flatMap { it.archiveFile })
    inputs.file(tasks.shadowJar.flatMap { it.archiveFile })
    inputs.file(obfuscationMapping)
    inputs.property("pluginVersion", essentialsDxVersion)
    doLast {
        val mapping = obfuscationMapping.get().asFile.readLines().filter { it.isNotEmpty() && !it[0].isWhitespace() && it.endsWith(":") }
        val renamed = mapping.count {
            val names = it.removeSuffix(":").split(" -> ")
            names.size == 2 && names[0] != names[1]
        }
        check(renamed >= 50) { "Expected substantial internal renaming, found only $renamed classes." }
        ZipFile(tasks.shadowJar.get().archiveFile.get().asFile).use { baseline ->
            ZipFile(obfuscatedJar.get().archiveFile.get().asFile).use { result ->
                val entries = result.entries().asSequence().toList()
                val metadata = result.getEntry("plugin.yml") ?: error("Missing plugin.yml")
                val declaredVersion = result.getInputStream(metadata).bufferedReader(Charsets.UTF_8).use { reader ->
                    reader.readLines().firstOrNull { it.startsWith("version:") }?.substringAfter(":")?.trim()
                }
                check(declaredVersion == essentialsDxVersion) {
                    "Packaged plugin.yml version $declaredVersion does not match $essentialsDxVersion."
                }
                check(entries.map { it.name }.distinct().size == entries.size) { "Duplicate JAR entries." }
                check(entries.none { it.name.endsWith(".java") || it.name.endsWith("mapping.txt") || it.name.startsWith("private/") }) {
                    "Source or private build files must not be packaged."
                }
                baseline.entries().asSequence().filter { !it.isDirectory && !it.name.endsWith(".class") && it.name != "META-INF/MANIFEST.MF" }.forEach { original ->
                    val retained = result.getEntry(original.name) ?: error("Missing resource: ${original.name}")
                    check(baseline.getInputStream(original).use { it.readBytes() }.contentEquals(result.getInputStream(retained).use { it.readBytes() })) {
                        "Resource changed: ${original.name}"
                    }
                }
                listOf("com/dravorax/essentialsdx/EssentialsDxPlugin.class",
                    "com/dravorax/essentialsdx/api/EssentialsDxApi.class",
                    "com/dravorax/essentialsdx/region/RegionProvider.class",
                    "com/dravorax/essentialsdx/integration/vault/VaultBridge.class").forEach {
                    check(result.getEntry(it) != null) { "Missing stable entry point: $it" }
                }
                check(result.getEntry("com/dravorax/essentialsdx/kits/KitService.class") == null) { "Kit implementation was not renamed." }
                check(result.getEntry("com/dravorax/essentialsdx/internal/ProtectedStrings.class") != null) { "Missing string bootstrap." }
                check(entries.none { it.name.startsWith("com/github/retrooper/") || it.name.startsWith("io/github/retrooper/") }) {
                    "The optional PacketEvents dependency must not be bundled."
                }
            }
        }
        logger.lifecycle("Obfuscation verified: $renamed renamed classes; resources/notices preserved; no sources or mapping packaged.")
    }
}

tasks.jar { archiveClassifier.set("unshaded") }
tasks.assemble { dependsOn(tasks.shadowJar) }

tasks.withType<Jar>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    manifest.attributes["Implementation-Title"] = "EssentialsDX"
    manifest.attributes["Implementation-Version"] = project.version
    manifest.attributes["EssentialsDX-License"] = "GPL-3.0-only"
    manifest.attributes["EssentialsDX-License-File"] = "META-INF/LICENSE"
}
