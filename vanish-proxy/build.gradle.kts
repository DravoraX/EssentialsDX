import com.dravorax.build.ProtectStrings
import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import java.net.URLClassLoader
import java.util.zip.ZipFile

plugins {
    java
    id("com.gradleup.shadow")
}

group = rootProject.group
version = rootProject.version
base.archivesName.set("EssentialsDX-Vanish-Proxy")
val proxyVersion = version.toString()
val proxyMain = "com.dravorax.essentialsdx.vanishproxy.VanishProxy"

val obfuscator by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.codemc.io/repository/maven-releases/") {
        content { includeGroup("com.github.retrooper") }
    }
}

dependencies {
    obfuscator("com.guardsquare:proguard-base:7.10.0")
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
    inputs.property("version", proxyVersion)
    filesMatching("velocity-plugin.json") { expand("version" to proxyVersion) }
    from(rootProject.file("LICENSE")) { into("META-INF") }
    from(rootProject.file("NOTICE")) { into("META-INF") }
    from(rootProject.file("THIRD_PARTY_NOTICES.md")) { into("META-INF") }
}
tasks.withType<ShadowJar>().configureEach {
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    relocate("org.postgresql", "com.dravorax.essentialsdx.vanishproxy.lib.postgresql")
    mergeServiceFiles()
    append("META-INF/LICENSE", "\n\n----- NEXT BUNDLED LICENSE -----\n\n")
    append("META-INF/LICENSE.txt", "\n\n----- NEXT BUNDLED LICENSE -----\n\n")
    exclude("module-info.class", "META-INF/versions/**/module-info.class")
}
tasks.withType<Jar>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    manifest.attributes["Implementation-Title"] = "EssentialsDX Network Vanish"
    manifest.attributes["Implementation-Version"] = proxyVersion
    manifest.attributes["Implementation-Vendor"] = "DravoraX"
    manifest.attributes["Bundle-License"] = "https://www.gnu.org/licenses/gpl-3.0.html"
}
tasks.shadowJar { archiveClassifier.set("") }
tasks.jar { archiveClassifier.set("unshaded") }
tasks.assemble { dependsOn(tasks.shadowJar) }

val privateObfuscation = layout.buildDirectory.dir("private/obfuscation")
val obfuscatedClasses = privateObfuscation.map { it.file("proxy-classes.jar") }
val obfuscationMapping = privateObfuscation.map { it.file("mapping.txt") }
val obfuscationRules = layout.projectDirectory.file("obfuscation.pro")
val obfuscationJava = javaToolchains.launcherFor {
    languageVersion.set(JavaLanguageVersion.of(21))
}
val obfuscateProxy by tasks.registering(JavaExec::class) {
    group = "build"
    description = "Rename internal Velocity plugin bytecode before shading PostgreSQL."
    dependsOn(tasks.jar)
    javaLauncher.set(obfuscationJava)
    classpath = obfuscator
    mainClass.set("proguard.ProGuard")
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
        check(modules.isDirectory) { "Proxy obfuscation requires a full Java 21 JDK." }
        modules.listFiles { file -> file.extension == "jmod" }!!.sortedBy { it.name }.forEach {
            arguments.addAll(listOf("-libraryjars", "${it.absolutePath}(!**.jar;!module-info.class)"))
        }
        setArgs(arguments)
    }
}
val protectProxyStrings by tasks.registering(ProtectStrings::class) {
    inputJar.set(obfuscatedClasses)
    dependsOn(obfuscateProxy)
    outputJar.set(privateObfuscation.map { it.file("proxy-protected-strings.jar") })
    decoderClass.set("com/dravorax/essentialsdx/vanishproxy/internal/ProtectedStrings")
    ownNamespace.set("com/dravorax/essentialsdx/vanishproxy/")
}
val protectedJar by tasks.registering(ShadowJar::class) {
    group = "build"
    description = "Package the obfuscated Network Vanish release for Velocity."
    dependsOn(protectProxyStrings)
    from(protectProxyStrings.flatMap { it.outputJar }.map { zipTree(it.asFile) })
    configurations = listOf(project.configurations.runtimeClasspath.get())
    destinationDirectory.set(layout.buildDirectory.dir("private-release"))
    manifest.attributes["EssentialsDX-Protection"] = "ProGuard + string constants"
    archiveClassifier.set("")
}
tasks.register("verifyProtectedJar") {
    group = "verification"
    description = "Verify the Network Vanish release and its Velocity and PacketEvents entry points."
    dependsOn(protectedJar)
    inputs.file(protectedJar.flatMap { it.archiveFile })
    inputs.file(obfuscationMapping)
    inputs.files(configurations.compileClasspath)
    inputs.property("pluginVersion", proxyVersion)
    doLast {
        val archive = protectedJar.get().archiveFile.get().asFile
        val proxyPath = proxyMain.replace('.', '/')
        val listenerMapping = obfuscationMapping.get().asFile.useLines { lines ->
            lines.firstOrNull { it.startsWith("$proxyMain\$OutboundPrivacy -> ") }
                ?.substringAfter(" -> ")?.removeSuffix(":")
        } ?: error("Missing PacketEvents listener mapping.")
        check(listenerMapping != "$proxyMain\$OutboundPrivacy") { "Packet listener was not obfuscated." }

        ZipFile(archive).use { jar ->
            val entries = jar.entries().asSequence().map { it.name }.toList()
            check(entries.distinct().size == entries.size) { "Network Vanish release contains duplicate paths." }
            check(entries.none {
                it.endsWith(".java") || it.endsWith("mapping.txt") || it.startsWith("private/")
                    || it.startsWith("com/github/retrooper/packetevents/")
            }) { "Network Vanish release contains private build files or the PacketEvents dependency." }
            check("$proxyPath.class" in entries)
            check("com/dravorax/essentialsdx/vanishproxy/internal/ProtectedStrings.class" in entries)
            check("$proxyPath\$OutboundPrivacy.class" !in entries && "$proxyPath\$Visibility.class" !in entries) {
                "The release contains an unobfuscated implementation class."
            }
            fun resource(name: String): String {
                val entry = jar.getEntry(name) ?: error("Missing Network Vanish release resource $name.")
                return jar.getInputStream(entry).bufferedReader().use { it.readText() }
            }
            val descriptor = resource("velocity-plugin.json")
            check(Regex(""""version"\s*:\s*"${Regex.escape(proxyVersion)}"""").containsMatchIn(descriptor))
            check(Regex(""""main"\s*:\s*"${Regex.escape(proxyMain)}"""").containsMatchIn(descriptor))
            check(Regex(""""id"\s*:\s*"packetevents"\s*,\s*"optional"\s*:\s*false""").containsMatchIn(descriptor))
            check("com.dravorax.essentialsdx.vanishproxy.lib.postgresql.Driver" in resource("META-INF/services/java.sql.Driver").lineSequence())
            listOf("LICENSE", "NOTICE", "THIRD_PARTY_NOTICES.md").forEach { resource("META-INF/$it") }
        }

        val runtime = (listOf(archive) + configurations.compileClasspath.get().files)
            .map { it.toURI().toURL() }.toTypedArray()
        URLClassLoader(runtime, ClassLoader.getPlatformClassLoader()).use { loader ->
            val plugin = Class.forName(proxyMain, false, loader)
            val constructor = plugin.getConstructor(
                loader.loadClass("com.velocitypowered.api.proxy.ProxyServer"),
                loader.loadClass("org.slf4j.Logger")
            )
            check(constructor.annotations.any { it.annotationClass.java.name == "com.google.inject.Inject" }) {
                "Velocity plugin injection metadata was lost."
            }
            val eventPackage = "com.velocitypowered.api.event"
            val events = mapOf(
                "start" to "$eventPackage.proxy.ProxyInitializeEvent",
                "gate" to "$eventPackage.player.ServerPreConnectEvent",
                "stop" to "$eventPackage.proxy.ProxyShutdownEvent"
            )
            events.forEach { (name, event) ->
                val handler = plugin.getDeclaredMethod(name, loader.loadClass(event))
                check(handler.annotations.any { it.annotationClass.java.name == "$eventPackage.Subscribe" }) {
                    "Velocity subscription was lost for $name."
                }
            }
            val listener = Class.forName(listenerMapping, false, loader)
            val packetEvent = loader.loadClass("com.github.retrooper.packetevents.event.PacketSendEvent")
            listener.getDeclaredMethod("onPacketSend", packetEvent)
        }
        logger.lifecycle("Verified obfuscated Network Vanish release, Velocity hooks, and relocated PostgreSQL driver.")
    }
}
