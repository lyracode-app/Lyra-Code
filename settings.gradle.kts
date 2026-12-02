pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    versionCatalogs {
        create("comboLibs") { from(files("third_party/ComboLite/gradle/libs.versions.toml")) }
    }
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}

rootProject.name = "Lyra Code"
include(":app")
include(":combolite")
include(":plugin-example")
project(":plugin-example").projectDir = file("examples/combolite-plugin")
include(":plugin-japanese-example")
project(":plugin-japanese-example").projectDir = file("examples/japanese-translation-plugin")
include(":lyra_x11")
include(":jlatexmath")
project(":jlatexmath").projectDir = file("third_party/jlatexmath")
 
