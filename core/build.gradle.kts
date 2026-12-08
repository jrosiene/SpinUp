import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Pure-Kotlin logic (BLE parsing, ride detection, geometry). No Android dependency,
// so `./gradlew :core:test` runs anywhere and is the fast feedback loop.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

// Target Java 17 bytecode (matches :app) without requiring a JDK 17 install.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}
