plugins {
    java
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.ow2.asm:asm:9.9")
    implementation("org.ow2.asm:asm-commons:9.9")
}

java.toolchain.languageVersion.set(JavaLanguageVersion.of(21))
