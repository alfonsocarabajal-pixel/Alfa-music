import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Sincronización de la letra del karaoke: Kotlin puro (sin Android), para usarlo también
// en la futura app de escritorio y para probarlo en GitHub con canciones reales.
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

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation(project(":motor-api"))
    testImplementation(project(":motor"))
}

tasks.withType<Test> {
    // La prueba con canciones reales (YouTube + ffmpeg) solo corre cuando se pide.
    if (project.hasProperty("probarKaraoke")) {
        systemProperty("probarKaraoke", "1")
        outputs.upToDateWhen { false }
    }
    maxHeapSize = "2g"
}
