import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}


android {
    namespace = "uy.eco.musica"
    compileSdk = 35

    defaultConfig {
        applicationId = "uy.eco.musica"
        minSdk = 26
        targetSdk = 35
        versionCode = (project.findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1
        versionName = "1.0.${versionCode}"

        // Playlists compartidas (Firebase). Vacío = función desactivada.
        fun prop(name: String) = (project.findProperty(name) as String?).orEmpty()
            .filter { it.isLetterOrDigit() || it == '-' }
        buildConfigField("String", "FS_PROJECT", "\"${prop("fsProject")}\"")
        buildConfigField("String", "FS_GROUP", "\"${prop("fsGroup")}\"")
    }

    // Firma fija: así cada versión nueva se instala encima de la anterior.
    // La clave la descifra la compilación automática con el secreto ALFA_KS_PASS.
    val keystorePath = System.getenv("ALFA_KEYSTORE")
    val keystorePass = System.getenv("ALFA_KS_PASS")
    val hasKey = !keystorePath.isNullOrBlank() && !keystorePass.isNullOrBlank()

    signingConfigs {
        if (hasKey) {
            create("personal") {
                storeFile = file(keystorePath!!)
                storePassword = keystorePass
                keyAlias = "alfa"
                keyPassword = keystorePass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName(if (hasKey) "personal" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/*.kotlin_module"
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.4")

    // Contrato con el «motor» (el extractor de YouTube va aparte y se actualiza solo).
    implementation(project(":motor-api"))
    implementation(project(":karaoke"))

    // Reproductor y sesión multimedia (notificación, pantalla bloqueada, auriculares)
    val media3 = "1.6.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3") // radios argentinas en HLS
    implementation("androidx.media3:media3-transformer:$media3") // tonos de llamada (recortar y guardar)
    implementation("androidx.work:work-runtime-ktx:2.10.1") // revisa dedicatorias nuevas en segundo plano
    // «Transmitir» a un Chromecast (reproductor estándar de Google, sin registrar nada)
    implementation("com.google.android.gms:play-services-cast-framework:22.1.0")
    implementation("androidx.mediarouter:mediarouter:1.7.0")
    implementation("androidx.appcompat:appcompat:1.7.0")

    // Interfaz
    implementation(platform("androidx.compose:compose-bom:2025.05.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Pruebas automáticas (corren en GitHub antes de publicar)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
}

// El motor incluido en la app (el que se usa hasta que se descargue uno más nuevo).
val motorAssets = layout.buildDirectory.dir("generated/motorAssets")
val copyMotor by tasks.registering(Copy::class) {
    dependsOn(":motor:motorDex")
    from(project(":motor").layout.buildDirectory.dir("motor")) {
        include("motor.jar", "motor-version.txt")
    }
    into(motorAssets.map { it.dir("motor") })
}
android.sourceSets["main"].assets.srcDir(motorAssets)
tasks.named("preBuild") { dependsOn(copyMotor) }

