plugins {
    id("java-library")
    kotlin("jvm")
}

group = "com.retrivedmods.wrelay"
version = "1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
    }
}

dependencies {

    testImplementation(libs.junit.jupiter.api)
    testRuntimeOnly(libs.junit.jupiter.engine)

    implementation(platform(libs.log4j.bom))
    implementation(libs.log4j.api)
    implementation(libs.log4j.core)
    implementation(libs.jose4j)
    implementation(libs.jackson.databind)
    implementation(libs.kotlinx.coroutines.core)

    // Use api to expose these to the app module
    api(libs.minecraft.auth)
    api(project(":relay:Network:transport-raknet"))
    // Replaced vendored v898 protocol modules with latest CloudburstMC Protocol (1.26.40+ codecs)
    api("org.cloudburstmc.protocol:bedrock-connection:3.0.0.Beta14-SNAPSHOT") {
        exclude(group = "org.cloudburstmc.netty", module = "netty-transport-raknet")
    }
    api(libs.bundles.netty)

    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}

kotlin {
    jvmToolchain(17)
}
