import com.google.firebase.appdistribution.gradle.firebaseAppDistribution
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.dagger.hilt.android")
    id("com.google.devtools.ksp")
    id("com.google.firebase.appdistribution")
    id("io.gitlab.arturbosch.detekt")
    id("org.jlleitschuh.gradle.ktlint")
}

// Lectura segura de config local para Firebase App Distribution.
// Si no están definidos, se usan strings vacíos para no romper el build de quien no libera.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val firebaseAppIdValue: String =
    (localProps.getProperty("firebaseAppId") ?: project.findProperty("firebaseAppId") as? String).orEmpty()
val firebaseServiceCredentialsFileValue: String =
    (localProps.getProperty("firebaseServiceCredentialsFile")
        ?: project.findProperty("firebaseServiceCredentialsFile") as? String).orEmpty()

val localSupabaseUrl: String =
    localProps.getProperty("localSupabaseUrl") ?: "http://192.168.0.1:54331"
val localSupabaseAnonKey: String =
    localProps.getProperty("localSupabaseAnonKey") ?: "REPLACE_WITH_LOCAL_ANON_KEY"
// Auto-incrementing build number for Firebase App Distribution (so testers can tell builds apart).
val versionPropsFile = file("version.properties")
val versionProps = Properties().apply {
    if (versionPropsFile.exists()) versionPropsFile.inputStream().use { load(it) }
}
val buildNumber: Int = (versionProps.getProperty("VERSION_BUILD") ?: "0").toInt()
// Solo incrementar la versión cuando se va a SUBIR a Firebase (deploy real),
// no en un assembleRelease suelto de verificación. Así el número sube de 1 en 1 por deploy.
val isFirebaseUpload = gradle.startParameter.taskNames.any {
    it.contains("appDistributionUpload", ignoreCase = true)
}
// En CI el número lo inyecta el pipeline (-PbuildNumber=N) y NO se escribe version.properties.
val ciBuildNumber: Int? = (project.findProperty("buildNumber") as? String)?.toIntOrNull()
val nextBuildNumber: Int = ciBuildNumber
    ?: if (isFirebaseUpload) buildNumber + 1 else buildNumber
if (isFirebaseUpload && ciBuildNumber == null) {
    versionProps.setProperty("VERSION_BUILD", nextBuildNumber.toString())
    versionPropsFile.outputStream().use { versionProps.store(it, "Auto-incremented build number") }
}

// Firma de release: variables de entorno (CI) o local.properties. Si faltan, se firma con debug
// (builds locales y CI de verificación siguen funcionando, pero NO son distribuibles de forma estable).
fun signingValue(key: String): String? =
    System.getenv(key)?.takeIf { it.isNotBlank() } ?: localProps.getProperty(key)?.takeIf { it.isNotBlank() }
val releaseKeystorePath: String? = signingValue("KEYSTORE_FILE")
val hasReleaseSigning: Boolean = releaseKeystorePath != null && file(releaseKeystorePath).exists() &&
    signingValue("KEYSTORE_PASSWORD") != null && signingValue("KEY_ALIAS") != null && signingValue("KEY_PASSWORD") != null
android {
    namespace = "com.coreinsight.drone"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.coreinsight.drone"
        minSdk = 26
        targetSdk = 34
        versionCode = if (nextBuildNumber > 0) nextBuildNumber else 1
        versionName = "1.0.${if (nextBuildNumber > 0) nextBuildNumber else 0}"

        buildConfigField("String", "STORAGE_BUCKET", "\"inspection-photos\"")

        // DJI API Key placeholder (set real key in local.properties)
        manifestPlaceholders["DJI_API_KEY"] = project.findProperty("DJI_API_KEY") as? String ?: "SIMULATOR_MODE_NO_KEY"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    // Ambientes: prod (Supabase producción, se libera a Firebase) / local (Supabase local, validación).
    flavorDimensions += "env"
    productFlavors {
        create("prod") {
            dimension = "env"
            buildConfigField("String", "SUPABASE_URL", "\"https://esphlzrzwmzeozjmyvqm.supabase.co\"")
            buildConfigField("String", "SUPABASE_ANON_KEY", "\"sb_publishable_zzmHc3HfGDfl6cAvgYbO2Q_575YjS0v\"")
        }
        create("local") {
            dimension = "env"
            applicationIdSuffix = ".local"
            versionNameSuffix = "-local"
            // URL/key del Supabase local: ver ENVIRONMENTS.md. Se leen de local.properties.
            buildConfigField("String", "SUPABASE_URL", "\"$localSupabaseUrl\"")
            buildConfigField("String", "SUPABASE_ANON_KEY", "\"$localSupabaseAnonKey\"")
        }
    }
    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = signingValue("KEYSTORE_PASSWORD")
                keyAlias = signingValue("KEY_ALIAS")
                keyPassword = signingValue("KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName(if (hasReleaseSigning) "release" else "debug")
            buildConfigField("Boolean", "SIMULATOR_MODE", "false")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )

            firebaseAppDistribution {
                appId = firebaseAppIdValue
                serviceCredentialsFile = firebaseServiceCredentialsFileValue
                groups = "testers"
                releaseNotes = "Build de prueba"
            }
        }
        debug {
            isMinifyEnabled = false
            buildConfigField("Boolean", "SIMULATOR_MODE", "true")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        // Baseline: el CI solo falla con problemas NUEVOS. Reducir la deuda y regenerar con :app:updateLintBaseline.
        baseline = file("lint-baseline.xml")
        abortOnError = true
    }
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/rxjava.properties"
            excludes += "/META-INF/INDEX.LIST"
            excludes += "/META-INF/io.netty.versions.properties"
        }
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

// Análisis estático. Los baselines congelan la deuda actual: el CI solo falla con problemas NUEVOS.
// Para regenerar tras pagar deuda: ./gradlew :app:detektBaseline  y  :app:ktlintGenerateBaseline
detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    baseline = rootProject.file("config/detekt/baseline.xml")
    source.setFrom("src/main/java", "src/test/java")
    parallel = true
}
ktlint {
    android.set(true)
    baseline.set(rootProject.file("config/ktlint/baseline.xml"))
    filter {
        exclude { it.file.path.contains("/build/") }
        // Stubs del SDK de DJI (no son código propio)
        exclude("**/dji/sdk/**", "**/dji/v5/**")
    }
}
// Export Room schemas to version-controlled JSON (app/schemas) so future schema
// changes can be migrated and validated instead of relying on destructive recreation.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // AndroidX Core
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.fragment:fragment-ktx:1.6.2")
    implementation("androidx.activity:activity-ktx:1.8.2")

    // Lifecycle + ViewModel
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")

    // Navigation
    implementation("androidx.navigation:navigation-fragment-ktx:2.7.6")
    implementation("androidx.navigation:navigation-ui-ktx:2.7.6")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")

    // Hilt DI
    implementation("com.google.dagger:hilt-android:2.50")
    ksp("com.google.dagger:hilt-compiler:2.50")
    implementation("androidx.hilt:hilt-navigation-fragment:1.1.0")

    // Room (offline queue + cache)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Networking (Supabase REST API)
    implementation("com.squareup.retrofit2:retrofit:2.9.0")
    implementation("com.squareup.retrofit2:converter-gson:2.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")

    // Gson
    implementation("com.google.code.gson:gson:2.10.1")

    // DJI Mobile SDK V5
    // Comment out for smartphone-only simulator builds if DJI maven is unavailable
    // implementation("com.dji:dji-sdk-v5-aircraft:5.9.0")
    // implementation("com.dji:dji-sdk-v5-networkImp:5.9.0")
    // compileOnly("com.dji:dji-sdk-v5-aircraft-provided:5.9.0")

    // Image loading
    implementation("io.coil-kt:coil:2.5.0")

    // CameraX (real phone camera capture in simulator mode)
    implementation("androidx.camera:camera-core:1.3.1")
    implementation("androidx.camera:camera-camera2:1.3.1")
    implementation("androidx.camera:camera-lifecycle:1.3.1")
    implementation("androidx.camera:camera-view:1.3.1")

    // Security (encrypted shared preferences / keystore)
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // WorkManager (background sync)
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    implementation("androidx.hilt:hilt-work:1.1.0")
    ksp("androidx.hilt:hilt-compiler:1.1.0")
    implementation("androidx.startup:startup-runtime:1.1.1")

    // Google Maps (for flight plan visualization)
    implementation("com.google.android.gms:play-services-maps:18.2.0")
    implementation("com.google.android.gms:play-services-location:21.0.1")

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
    testImplementation("io.mockk:mockk:1.13.9")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
}
