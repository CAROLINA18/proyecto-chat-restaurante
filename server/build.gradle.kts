plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    application
}

group = "co.kevinspizza"
version = "1.0.0"

kotlin { jvmToolchain(21) }

application { mainClass.set("co.kevinspizza.server.MainKt") }

dependencies {
    implementation("io.ktor:ktor-server-core-jvm:3.3.3")
    implementation("io.ktor:ktor-server-netty-jvm:3.3.3")
    implementation("io.ktor:ktor-server-content-negotiation-jvm:3.3.3")
    implementation("io.ktor:ktor-serialization-kotlinx-json-jvm:3.3.3")
    implementation("io.ktor:ktor-server-status-pages-jvm:3.3.3")
    implementation("org.xerial:sqlite-jdbc:3.51.1.0")
    implementation("ch.qos.logback:logback-classic:1.5.21")
    implementation("com.google.firebase:firebase-admin:9.10.0")
    testImplementation(kotlin("test"))
    testImplementation("io.ktor:ktor-server-test-host-jvm:3.3.3")
}

tasks.test { useJUnitPlatform() }
