plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.lyracode.example.plugin"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.lyracode.example.plugin"
        minSdk = 26
        targetSdk = 37
        versionCode = 6
        versionName = "3.2"
    }
    buildFeatures.compose = true
    // Keep plugin resources in a different package from the host (0x7f).
    androidResources.additionalParameters += listOf("--package-id", "0x85")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// The plugin is loaded by Lyra. Ship only its own classes.
configurations.matching { it.name.endsWith("RuntimeClasspath") }.configureEach {
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
}
dependencies {
    compileOnly(project(":combolite"))
    compileOnly(comboLibs.koin.android)
    compileOnly(platform(libs.androidx.compose.bom))
    compileOnly(libs.androidx.compose.material3)
}
