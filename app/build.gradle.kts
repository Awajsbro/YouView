import java.util.Properties

plugins {
    id("com.android.application")
}

val versionProps = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}
val appVersionCode = (System.getenv("YOUVIEW_VERSION_CODE") ?: versionProps.getProperty("VERSION_CODE")).toInt()
val appVersionName = System.getenv("YOUVIEW_VERSION_NAME") ?: versionProps.getProperty("VERSION_NAME")
val updateManifestUrl = System.getenv("YOUVIEW_UPDATE_MANIFEST_URL")
    ?: versionProps.getProperty("UPDATE_MANIFEST_URL")
    ?: ""

val signingPropsFile = rootProject.file("signing/keystore.properties")
val signingProps = Properties().apply {
    if (signingPropsFile.isFile) {
        signingPropsFile.inputStream().use { load(it) }
    }
}

fun signingValue(envName: String, propName: String): String? =
    System.getenv(envName)?.takeIf { it.isNotBlank() }
        ?: signingProps.getProperty(propName)?.takeIf { it.isNotBlank() }

android {
    namespace = "app.youview"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.youview"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("String", "UPDATE_MANIFEST_URL", "\"${updateManifestUrl.replace("\"", "\\\"")}\"")
        // Test APKs only (names like 1.0.0-pr6 / *-test*). Production VERSION_NAME
        // from scripts/ci-release-version.sh is plain semver (e.g. 1.0.0) and must
        // never enable DEBUG_SEEK_NEAR_END / DEBUG_QUEUE.
        val enableTestHooks =
            appVersionName.contains("-pr", ignoreCase = true) ||
                appVersionName.contains(".pr", ignoreCase = true) ||
                appVersionName.contains("test", ignoreCase = true)
        buildConfigField("boolean", "ENABLE_TEST_HOOKS", enableTestHooks.toString())
    }

    flavorDimensions += "cpu"
    productFlavors {
        create("arm64") {
            dimension = "cpu"
            ndk {
                abiFilters.clear()
                abiFilters += "arm64-v8a"
            }
        }
        create("x86_64") {
            dimension = "cpu"
            ndk {
                abiFilters.clear()
                abiFilters += "x86_64"
            }
        }
    }

    signingConfigs {
        create("release") {
            val keystorePath = signingValue("YOUVIEW_KEYSTORE", "storeFile")
            val storePassword = signingValue("YOUVIEW_STORE_PASSWORD", "storePassword")
            val keyAlias = signingValue("YOUVIEW_KEY_ALIAS", "keyAlias")
            val keyPassword = signingValue("YOUVIEW_KEY_PASSWORD", "keyPassword")
            if (!keystorePath.isNullOrBlank()) {
                val keystoreFile = file(keystorePath).let { candidate ->
                    if (candidate.isAbsolute) candidate else rootProject.file(keystorePath)
                }
                storeFile = keystoreFile
                this.storePassword = storePassword
                this.keyAlias = keyAlias
                this.keyPassword = keyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        buildConfig = true
    }
    // aapt drops assets whose names start with '_' by default. WebExtension
    // locale packs live in _locales/, so override the ignore pattern (same as
    // Mozilla's geckoview_example) or uBlock/bgplay/YCS install as invalid.
    androidResources {
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:.*:!CVS:!thumbs.db:!picasa.ini:!*~"
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

val syncCompat = tasks.register<Copy>("syncCompat") {
    from(rootProject.file("compat"))
    into(layout.projectDirectory.dir("src/main/assets/extensions/youview-helper"))
}

tasks.named("preBuild").configure { dependsOn(syncCompat) }

fun missingReleaseSigning(): List<String> {
    val required = listOf(
        "YOUVIEW_KEYSTORE" to "storeFile",
        "YOUVIEW_STORE_PASSWORD" to "storePassword",
        "YOUVIEW_KEY_ALIAS" to "keyAlias",
        "YOUVIEW_KEY_PASSWORD" to "keyPassword",
    )
    return required
        .filter { (envName, propName) -> signingValue(envName, propName).isNullOrBlank() }
        .map { it.first }
}

tasks.configureEach {
    if (
        name == "assembleRelease" ||
        name == "assembleArm64Release" ||
        name == "packageRelease" ||
        name == "packageArm64Release" ||
        name == "bundleRelease" ||
        name == "bundleArm64Release"
    ) {
        doFirst {
            val missing = missingReleaseSigning()
            if (missing.isNotEmpty()) {
                throw GradleException(
                    "Release signing requires committed signing/keystore.properties " +
                        "or environment overrides: ${missing.joinToString(", ")}. " +
                        "Refusing to produce an unsigned or debug-signed APK.",
                )
            }
            val keystorePath = signingValue("YOUVIEW_KEYSTORE", "storeFile")!!
            val keystore = file(keystorePath).let { candidate ->
                if (candidate.isAbsolute) candidate else rootProject.file(keystorePath)
            }
            if (!keystore.isFile) {
                throw GradleException("Release keystore does not exist: ${keystore.absolutePath}")
            }
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.media:media:1.7.0")
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.2.10")
    add("arm64Implementation", "org.mozilla.geckoview:geckoview-arm64-v8a:162.0.20261218144139")
    add("x86_64Implementation", "org.mozilla.geckoview:geckoview-x86_64:162.0.20261218144139")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin" && requested.name.startsWith("kotlin-stdlib")) {
            useVersion("2.2.10")
        }
    }
}
