import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// El «motor»: el extractor de YouTube, compilado aparte para que la app lo descargue y lo
// cambie sola (sin reinstalar) cuando YouTube cambia algo.
plugins {
    id("org.jetbrains.kotlin.jvm")
}

val npeVersion = (project.findProperty("npeVersion") as String?)
    ?.takeIf { it.isNotBlank() && it != "null" } ?: "v0.27.2"
// Versión del motor: la del extractor + el número de armado («v0.27.2+130»).
val motorVersion = npeVersion + "+" + ((project.findProperty("motorBuild") as String?)?.toIntOrNull() ?: 0)

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

val r8Tool: Configuration by configurations.creating
val desugarConfig: Configuration by configurations.creating
val desugarLib: Configuration by configurations.creating

dependencies {
    compileOnly(project(":motor-api"))
    implementation("com.github.TeamNewPipe:NewPipeExtractor:$npeVersion")

    testImplementation(project(":motor-api"))
    testImplementation("junit:junit:4.13.2")

    r8Tool("com.android.tools:r8:8.5.35")
    desugarConfig("com.android.tools:desugar_jdk_libs_configuration_nio:2.1.4")
    desugarLib("com.android.tools:desugar_jdk_libs_nio:2.1.4")
}

// Versión del extractor, para que la app sepa qué motor está usando.
val generatedSrc = layout.buildDirectory.dir("generated/buildinfo")
val buildInfo by tasks.registering {
    val out = generatedSrc
    val v = motorVersion
    inputs.property("npe", v)
    outputs.dir(out)
    doLast {
        val f = out.get().file("uy/eco/musica/motor/BuildInfo.kt").asFile
        f.parentFile.mkdirs()
        f.writeText("package uy.eco.musica.motor\n\ninternal object BuildInfo {\n    const val NPE_VERSION = \"$v\"\n}\n")
    }
}
sourceSets["main"].kotlin.srcDir(generatedSrc)
tasks.named("compileKotlin") { dependsOn(buildInfo) }

/**
 * Convierte el motor y todo lo que usa (extractor, Kotlin, etc.) al formato de Android
 * (dex), achicado con R8, en un solo archivo: build/motor/motor.jar.
 */
val motorDex by tasks.registering {
    val jarTask = tasks.named<Jar>("jar")
    dependsOn(jarTask, ":motor-api:jar")
    val runtime = configurations.named("runtimeClasspath")
    val apiJar = project(":motor-api").layout.buildDirectory.file("libs/motor-api.jar")
    val outDir = layout.buildDirectory.dir("motor")
    val rules = file("motor-rules.pro")
    val mv = motorVersion
    inputs.files(jarTask, runtime, rules)
    inputs.property("version", mv)
    outputs.dir(outDir)
    doLast {
        val sdk = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
            ?: error("Falta ANDROID_HOME para armar el motor")
        val androidJar = File(sdk, "platforms").listFiles().orEmpty()
            .filter { File(it, "android.jar").exists() }
            .maxByOrNull { it.name.removePrefix("android-").toIntOrNull() ?: 0 }
            ?.let { File(it, "android.jar") } ?: error("No se encontró android.jar en $sdk")
        val out = outDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        val r8Jar = r8Tool.files.first { it.name.startsWith("r8") }
        val config = File(out, "desugar.json")
        zipTree(desugarConfig.files.first { it.name.contains("configuration") }).matching { include("META-INF/desugar/d8/desugar.json") }
            .singleFile.copyTo(config, overwrite = true)
        val keepDesugar = File(out, "desugar-keep.pro")
        val r8Out = File(out, "r8").apply { mkdirs() }
        val l8Out = File(out, "l8").apply { mkdirs() }

        fun run(main: String, vararg args: String) {
            val p = ProcessBuilder(listOf("java", "-cp", r8Jar.absolutePath, main) + args).inheritIO().start()
            check(p.waitFor() == 0) { "$main falló" }
        }
        run(
            "com.android.tools.r8.R8", "--release", "--min-api", "26",
            "--lib", androidJar.absolutePath,
            "--classpath", apiJar.get().asFile.absolutePath,
            "--desugared-lib", config.absolutePath,
            "--desugared-lib-pg-conf-output", keepDesugar.absolutePath,
            "--pg-conf", rules.absolutePath,
            "--output", r8Out.absolutePath,
            jarTask.get().archiveFile.get().asFile.absolutePath,
            *runtime.get().files.map { it.absolutePath }.toTypedArray(),
        )
        run(
            "com.android.tools.r8.L8", "--release", "--min-api", "26",
            "--lib", androidJar.absolutePath,
            "--desugared-lib", config.absolutePath,
            "--pg-conf", keepDesugar.absolutePath,
            "--output", l8Out.absolutePath,
            *desugarLib.files.map { it.absolutePath }.toTypedArray(),
        )
        // Un solo archivo con todos los .dex (classes.dex, classes2.dex, …).
        val dexes = (r8Out.listFiles().orEmpty().filter { it.name.endsWith(".dex") }.sortedBy { it.name } +
            l8Out.listFiles().orEmpty().filter { it.name.endsWith(".dex") }.sortedBy { it.name })
        val zip = File(out, "motor.jar")
        ZipOutputStream(zip.outputStream()).use { z ->
            dexes.forEachIndexed { i, f ->
                z.putNextEntry(ZipEntry(if (i == 0) "classes.dex" else "classes${i + 1}.dex"))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
        File(out, "motor-version.txt").writeText(motorVersion)
        println("Motor armado: ${zip.length() / 1024} KB, ${dexes.size} dex, versión $motorVersion")
    }
}

tasks.withType<Test> {
    // La prueba contra YouTube solo corre cuando se pide (revisión diaria), no en cada compilación.
    onlyIf { project.hasProperty("probarMotor") }
}
