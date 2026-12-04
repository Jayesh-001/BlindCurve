import java.net.URI
import java.io.StringReader
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val backendUrl = providers.gradleProperty("BC_BACKEND_URL")
    .orElse(providers.environmentVariable("BC_BACKEND_URL"))

val disabledMapsKey = "BLINDCURVE_MAPS_DISABLED"
val localSecrets = providers.fileContents(rootProject.layout.projectDirectory.file("secrets.properties")).asText.map {
    Properties().apply { load(StringReader(it)) }
}
val mapsKeyPattern = Regex("[A-Za-z0-9_-]{25,100}")

fun mapsKey(name: String): String = providers.environmentVariable(name)
    .orElse(localSecrets.map { it.getProperty(name, "") })
    .orElse("").get().trim()
    .takeIf(mapsKeyPattern::matches) ?: disabledMapsKey

// Android client keys ship in the APK. Apply Cloud app and API restrictions to each signing variant.
val debugMapsKey = mapsKey("BC_MAPS_API_KEY")
val releaseMapsKey = mapsKey("BC_MAPS_RELEASE_API_KEY")

fun javaStringLiteral(value: String): String = buildString {
    append('"')
    value.forEach { character ->
        when (character) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            else -> append(character)
        }
    }
    append('"')
}

android {
    namespace = "com.blindcurve.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.blindcurve.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField(
            "boolean", "BC_GOOGLE_MAP_PIN_PERSISTENCE",
            providers.environmentVariable("BC_GOOGLE_MAP_PIN_PERSISTENCE").orNull.equals("true", ignoreCase = true).toString(),
        )
        buildConfigField("String", "BC_BACKEND_URL", javaStringLiteral(backendUrl.orElse("").get()))
    }

    buildTypes {
        debug {
            buildConfigField("String", "BC_PLACES_API_KEY", javaStringLiteral(mapsKey("BC_PLACES_API_KEY")))
            buildConfigField("boolean", "BC_MAPS_CONFIGURED", (debugMapsKey != disabledMapsKey).toString())
            manifestPlaceholders["blindCurveMapsKey"] = debugMapsKey
            buildConfigField(
                "String",
                "BC_BACKEND_URL",
                javaStringLiteral(backendUrl.orElse("http://127.0.0.1:8080").get()),
            )
        }
        release {
            buildConfigField("String", "BC_PLACES_API_KEY", javaStringLiteral(mapsKey("BC_PLACES_RELEASE_API_KEY")))
            buildConfigField("boolean", "BC_MAPS_CONFIGURED", (releaseMapsKey != disabledMapsKey).toString())
            manifestPlaceholders["blindCurveMapsKey"] = releaseMapsKey
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

ksp {
    arg("room.schemaLocation", layout.projectDirectory.dir("schemas").asFile.absolutePath)
}

dependencies {
    constraints {
        implementation("androidx.fragment:fragment:1.3.0") {
            because("Activity Result permission callbacks require Fragment 1.3.0 or newer")
        }
    }

    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.12.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel:2.10.0")
    implementation("androidx.navigation:navigation-compose:2.9.7")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.work:work-runtime-ktx:2.11.2")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("com.google.maps.android:maps-compose:6.9.0")
    implementation("com.google.android.libraries.places:places:5.0.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    debugImplementation("org.eclipse.paho:org.eclipse.paho.mqttv5.client:1.2.5")
    ksp("androidx.room:room-compiler:2.8.5")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}

android.sourceSets.getByName("test").resources.srcDir("../../simulation/scenarios")
android.sourceSets.getByName("debug").assets.srcDir("../../simulation/scenarios/signed-encounter")

providers.environmentVariable("BC_LAN_PUBLIC_ASSETS").orNull?.let { path ->
    val assets = file(path)
    val certificateNames = listOf("lan-mqtt-ca.pem", "lan-rest-ca.pem")
    require(assets.listFiles()?.map { it.name }?.toSet() == certificateNames.toSet()) {
        "LAN assets must contain only the two public CAs."
    }
    val certificate = Regex("""\s*-----BEGIN CERTIFICATE-----[A-Za-z0-9+/=\s]+-----END CERTIFICATE-----\s*""")
    certificateNames.forEach { name ->
        require(assets.resolve(name).readText().matches(certificate)) { "Expected a single public certificate in $name." }
    }
    val rest = URI(backendUrl.get())
    require(rest.scheme == "https" && rest.host != null && rest.port == 8443 &&
        rest.userInfo == null && rest.path.isEmpty() && rest.query == null && rest.fragment == null
    ) { "LAN assets require an HTTPS address on port 8443." }
    android.sourceSets.getByName("debug").assets.srcDir(assets)
}
