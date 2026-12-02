plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Build the pinned fork with the host toolchain. Its standalone build also
// configures publishing, demo applications and AGP 8 convention plugins.
val core = rootProject.file("third_party/ComboLite/comboLite-core")
android {
    namespace = "com.combo.core"
    compileSdk = 37
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("plugin-api.pro")
    }
    sourceSets["main"].kotlin.directories.add(core.resolve("src/main/kotlin").absolutePath)
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures.compose = true
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.kotlinx.coroutines.android)
    implementation(kotlin("reflect"))
    implementation(comboLibs.kotlinx.serialization.json)
    implementation(comboLibs.dexlib2)
    implementation(comboLibs.koin.android)
    implementation(comboLibs.timber)
}
