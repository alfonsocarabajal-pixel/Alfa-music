import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Contrato entre la app y el «motor» (el extractor de YouTube, que se actualiza solo).
// Solo tipos simples: la app y el motor se cargan por separado.
plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}
