rootProject.name = "apple-music-patches"

pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/MorpheApp/registry")
            credentials {
                username = providers.gradleProperty("gpr.user").orNull ?: System.getenv("GITHUB_ACTOR")
                password = providers.gradleProperty("gpr.key").orNull ?: System.getenv("GITHUB_TOKEN")
            }
        }
        maven { url = uri("https://jitpack.io") }
    }
}

plugins {
    id("app.morphe.patches") version "2.1.0-dev.1"
}

// Build the same standalone Java library in both players. A checkout override is useful
// when testing an unpublished change across projects.
val localAutoMix = providers.gradleProperty("autoMixCoreDir").orNull
if (localAutoMix != null) {
    includeBuild(localAutoMix)
} else {
    sourceControl {
        gitRepository(uri("https://github.com/saboooor/automix-core.git")) {
            producesModule("ca.saboor:automix-core")
            producesModule("ca.saboor:automix-mdx")
        }
    }
}
