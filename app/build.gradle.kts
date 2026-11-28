import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Credenciales de la app de Strava de VeloMini: van en local.properties (no se suben a git)
//   strava.clientId=12345
//   strava.clientSecret=abc…
val localProps = Properties().apply {

    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "mx.velomini"
    compileSdk = 34

    defaultConfig {
        applicationId = "mx.velomini"
        minSdk = 26 // Android 8.0+; el teléfono objetivo trae Android 10 (API 29)
        targetSdk = 34
        versionCode = 1
        versionName = "0.5.0-prototipo"
        buildConfigField("String", "STRAVA_CLIENT_ID", "\"${localProps.getProperty("strava.clientId", "")}\"")
        buildConfigField("String", "STRAVA_CLIENT_SECRET", "\"${localProps.getProperty("strava.clientSecret", "")}\"")
        // Solo español: quita cientos de traducciones de las librerías del APK
        resourceConfigurations += listOf("es")
    }

    // "ligero": sin acceso a notificaciones, para que Play Protect deje instalarlo desde WhatsApp/Drive.
    // La música se sigue controlando con teclas multimedia; solo no se ve el título de la canción.
    flavorDimensions += "musica"
    productFlavors {
        create("completo") { dimension = "musica" }
        create("ligero") {
            dimension = "musica"
            versionNameSuffix = "-ligero"
        }
    }

    buildTypes {

        release {
            // R8: elimina código y recursos sin usar → APK más chico y rápido en equipos modestos
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Prototipo: firmado con la llave de depuración para instalarlo directo en el teléfono
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    buildFeatures {
        buildConfig = true
    }
    compileOptions {

        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.fragment:fragment-ktx:1.8.2")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
    implementation("androidx.preference:preference-ktx:1.2.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // Mapas OpenStreetMap: sin API key y con caché de teselas (sirve offline en zonas ya vistas)
    implementation("org.osmdroid:osmdroid-android:6.1.18")
    // Mapas vectoriales sin conexión (.map de Mapsforge)
    implementation("org.osmdroid:osmdroid-mapsforge:6.1.18")
    // Ubicación fusionada de Google (GPS + Wi-Fi), la misma que usa Google Maps
    implementation("com.google.android.gms:play-services-location:21.3.0")
    testImplementation("junit:junit:4.13.2")



    // ANT+ oficial de Garmin (github.com/ant-wireless/ANT-Android-SDKs), ANT+ Shared Source License
    implementation(files("libs/antpluginlib_3-9-0.aar"))

}
