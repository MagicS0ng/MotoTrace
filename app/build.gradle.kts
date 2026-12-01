import java.net.URI
import java.net.URLEncoder
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

fun loadMapProperties(name: String): Properties = Properties().apply {
    val content = providers.fileContents(rootProject.layout.projectDirectory.file(name)).asText.orNull
    if (content != null) content.reader().use { load(it) }
}

val mapDefaults = loadMapProperties("map.defaults.properties")
val mapLocal = loadMapProperties("map.local.properties")
val keystoreProps = loadMapProperties("keystore.properties")

fun resolveSigningValue(propKey: String, fileKey: String, trimValue: Boolean = false): String {
    val raw = providers.gradleProperty(propKey).orNull
        ?: providers.environmentVariable(propKey).orNull
        ?: keystoreProps.getProperty(fileKey)
        ?: return ""
    return if (trimValue) raw.trim() else raw
}

val releaseSigningInputs = linkedMapOf(
    "RELEASE_STORE_FILE / storeFile" to resolveSigningValue("RELEASE_STORE_FILE", "storeFile", trimValue = true),
    "RELEASE_STORE_PASSWORD / storePassword" to resolveSigningValue("RELEASE_STORE_PASSWORD", "storePassword"),
    "RELEASE_KEY_ALIAS / keyAlias" to resolveSigningValue("RELEASE_KEY_ALIAS", "keyAlias", trimValue = true),
    "RELEASE_KEY_PASSWORD / keyPassword" to resolveSigningValue("RELEASE_KEY_PASSWORD", "keyPassword")
)
val missingSigningFields = releaseSigningInputs.filterValues { it.isBlank() }.keys
require(missingSigningFields.isEmpty() || missingSigningFields.size == releaseSigningInputs.size) {
    "Incomplete release signing configuration; missing: ${missingSigningFields.joinToString(", ")}"
}
val hasReleaseKeystore = missingSigningFields.isEmpty()
val requireReleaseSigning = (
    providers.gradleProperty("REQUIRE_RELEASE_SIGNING").orNull
        ?: providers.environmentVariable("REQUIRE_RELEASE_SIGNING").orNull
    )?.trim()?.equals("true", ignoreCase = true) == true
require(!requireReleaseSigning || hasReleaseKeystore) {
    "REQUIRE_RELEASE_SIGNING=true requires release signing credentials via keystore.properties or RELEASE_* variables"
}
val mapValues = mapDefaults.stringPropertyNames().associateWith { name ->
    providers.gradleProperty(name).orNull
        ?: providers.environmentVariable(name).orNull
        ?: mapLocal.getProperty(name)
        ?: mapDefaults.getProperty(name)
}.toMutableMap()

// Validate before generating code; diagnostics name the field without exposing credentials.
mapValues.keys.filter { it.endsWith("_GCJ02") }.forEach { name ->
    require(mapValues.getValue(name) in setOf("true", "false")) { "$name must be true or false" }
}
require(mapValues.getValue("MAP_DEFAULT_PRESET") in setOf(
    "vector_auto", "vector_dark", "vector_liberty", "sat_hybrid", "pixel_terrain", "vector_positron", "cn_amap_hd"
)) { "MAP_DEFAULT_PRESET must name a built-in map preset" }
val mapSubdomains = mapValues.getValue("MAP_TILE_SUBDOMAINS").split(',').map { it.trim() }
require(mapSubdomains.all { it.matches(Regex("[A-Za-z0-9-]+")) }) {
    "MAP_TILE_SUBDOMAINS must contain comma-separated subdomain tokens"
}
mapValues["MAP_TILE_SUBDOMAINS"] = mapSubdomains.joinToString(",")
val encodedMapKey = URLEncoder.encode(mapValues.getValue("MAP_API_KEY"), "UTF-8").replace("+", "%20")
mapValues.keys.filter { it.endsWith("_URL") }.forEach { name ->
    val template = mapValues.getValue(name).trim()
    if (name != "MAP_SATELLITE_LABEL_URL" || template.isNotEmpty()) {
        require("{key}" !in template || encodedMapKey.isNotEmpty()) { "$name requires MAP_API_KEY" }
        val isRaster = name in setOf("MAP_SATELLITE_TILE_URL", "MAP_SATELLITE_LABEL_URL", "MAP_ROAD_TILE_URL")
        if (isRaster) {
            require(listOf("{z}", "{x}", "{y}").all { it in template }) { "$name requires {z}, {x}, {y}" }
        }
        var checkUrl = template.replace("{key}", encodedMapKey)
        if (isRaster) {
            listOf("{z}", "{x}", "{y}").forEach { checkUrl = checkUrl.replace(it, "0") }
            checkUrl = checkUrl.replace("{s}", mapSubdomains.first())
        }
        val uri = runCatching { URI(checkUrl) }.getOrNull()
        require(uri != null && uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()) {
            "$name must be an HTTP(S) URL with supported placeholders"
        }
    }
    mapValues[name] = template.replace("{key}", encodedMapKey)
}

fun javaStringLiteral(value: String): String = "\"" + value.map { char ->
    when (char) {
        '\\' -> "\\\\"
        '"' -> "\\\""
        '\n' -> "\\n"
        '\r' -> "\\r"
        '\t' -> "\\t"
        else -> char.toString()
    }
}.joinToString("") + "\""

android {
    namespace = "com.mototrace.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mototrace.app"
        minSdk = 26
        //noinspection EditedTargetSdkVersion,ExpiredTargetSdkVersion
        targetSdk = 36
        versionCode = 5
        versionName = "0.5.0"

        mapValues.filterKeys { it != "MAP_API_KEY" }.forEach { (name, value) ->
            if (name.endsWith("_GCJ02")) {
                buildConfigField("boolean", name, value)
            } else {
                buildConfigField("String", name, javaStringLiteral(value))
            }
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
        ndk {
            // Keep 64-bit ARM native binary only (removes 31.4 MB of x86/x86_64/armeabi-v7a .so bloat)
            abiFilters += "arm64-v8a"
        }
        resourceConfigurations += listOf("zh", "en")
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                val releaseStorePath = releaseSigningInputs.getValue("RELEASE_STORE_FILE / storeFile")
                val resolvedStore = File(releaseStorePath).let { candidate ->
                    if (candidate.isAbsolute) candidate else rootProject.file(releaseStorePath)
                }
                require(resolvedStore.isFile) {
                    "Configured release keystore not found at ${resolvedStore.path}"
                }
                storeFile = resolvedStore
                storePassword = releaseSigningInputs.getValue("RELEASE_STORE_PASSWORD / storePassword")
                keyAlias = releaseSigningInputs.getValue("RELEASE_KEY_ALIAS / keyAlias")
                keyPassword = releaseSigningInputs.getValue("RELEASE_KEY_PASSWORD / keyPassword")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/*.kotlin_module"
            excludes += "DebugProbesKt.bin"
        }
    }
}

ksp {
    arg("room.generateKotlin", "true")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.core)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.exifinterface)
    implementation(libs.coil.compose)
    implementation(libs.maplibre.android)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}
