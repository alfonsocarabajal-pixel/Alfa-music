import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Alfa Music para Windows: la misma app, en la compu. Reutiliza el motor, el karaoke y Firebase.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

// Versión: 1.0.<número de armado> (el instalador de Windows exige tres números).
val pcBuild = (project.findProperty("pcBuild") as String?)?.toIntOrNull() ?: 1
val pcVersion = "1.0.$pcBuild"

fun prop(name: String) = (project.findProperty(name) as String?).orEmpty().filter { it.isLetterOrDigit() || it == '-' }

// Datos de Firebase y versión, generados en la compilación (vienen cifrados en el repositorio).
val generatedSrc = layout.buildDirectory.dir("generated/config")
val pcConfig by tasks.registering {
    val out = generatedSrc
    val values = mapOf("FS_PROJECT" to prop("fsProject"), "FS_GROUP" to prop("fsGroup"), "VERSION" to pcVersion)
    inputs.property("values", values.toString())
    outputs.dir(out)
    doLast {
        val f = out.get().file("uy/eco/musica/pc/Config.kt").asFile
        f.parentFile.mkdirs()
        f.writeText(buildString {
            append("package uy.eco.musica.pc\n\ninternal object Config {\n")
            values.forEach { (k, v) -> append("    const val $k = \"$v\"\n") }
            append("    const val BUILD = $pcBuild\n}\n")
        })
    }
}
sourceSets["main"].kotlin.srcDir(generatedSrc)

// Las radios de siempre (por si la primera vez no hay internet).
tasks.named<ProcessResources>("processResources") {
    from(rootProject.file("contenido/radios.json"))
}
tasks.named("compileKotlin") { dependsOn(pcConfig) }

val ffmpeg = "7.1-1.5.11"
val javacpp = "1.5.11"

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    // Sin la librería grande de íconos: los pocos que se usan están en Iconos.kt.
    implementation(project(":motor-api"))
    implementation(project(":motor"))
    implementation(project(":karaoke"))
    implementation("org.json:json:20240303")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    // Buscar la tele y los Chromecast en el wifi (mDNS).
    implementation("org.jmdns:jmdns:3.5.9")
    // Teclas multimedia del teclado aunque la app esté minimizada (Windows).
    implementation("net.java.dev.jna:jna:5.15.0")

    // Decodificador de audio (FFmpeg): lee el audio de YouTube y las radios.
    // Solo la parte de FFmpeg de JavaCV (sin OpenCV ni cámaras: no hacen falta y pesan mucho).
    implementation("org.bytedeco:javacv:$javacpp") { isTransitive = false }
    implementation("org.bytedeco:javacpp:$javacpp")
    implementation("org.bytedeco:ffmpeg:$ffmpeg")
    runtimeOnly("org.bytedeco:javacpp:$javacpp:windows-x86_64")
    runtimeOnly("org.bytedeco:ffmpeg:$ffmpeg:windows-x86_64")
    // Para las pruebas en GitHub (Linux).
    testRuntimeOnly("org.bytedeco:javacpp:$javacpp:linux-x86_64")
    testRuntimeOnly("org.bytedeco:ffmpeg:$ffmpeg:linux-x86_64")

    testImplementation("junit:junit:4.13.2")
}

compose.desktop {
    application {
        mainClass = "uy.eco.musica.pc.MainKt"
        jvmArgs += listOf("-Xmx768m", "-Dfile.encoding=UTF-8")
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "Alfa Music"
            packageVersion = pcVersion
            description = "Alfa Music para la compu"
            vendor = "Alfa Music"
            // Solo las partes de Java que usa la app (antes iban todas: el instalador pesaba 156 MB).
            modules(
                "java.desktop", "java.logging", "java.naming", "java.net.http", "java.prefs", "java.sql", "java.xml",
                "java.management", "java.scripting", "jdk.unsupported", "jdk.crypto.ec", "jdk.charsets", "jdk.zipfs",
                "jdk.httpserver", "jdk.accessibility",
            )
            windows {
                menu = true
                menuGroup = "Alfa Music"
                shortcut = true
                perUserInstall = true
                dirChooser = false
                // Siempre el mismo: así cada versión nueva se instala encima de la anterior.
                upgradeUuid = "6f1c2d4e-8a3b-4c5d-9e7f-a1b2c3d4e5f6"
                iconFile.set(project.file("icons/alfa.ico"))
            }
        }
    }
}
