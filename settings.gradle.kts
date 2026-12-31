import java.io.StringReader
import java.util.Properties

rootProject.name = "Limi"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

pluginManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

val localProperties =
    Properties().apply {
        providers
            .fileContents(layout.rootDirectory.file("local.properties"))
            .asText
            .orNull
            ?.let { load(StringReader(it)) }
    }

val gprUser =
    providers.gradleProperty("gpr.user").orNull?.takeIf { it.isNotBlank() }
        ?: localProperties.getProperty("gpr.user")?.takeIf { it.isNotBlank() }
        ?: providers.environmentVariable("GITHUB_ACTOR").orNull?.takeIf { it.isNotBlank() }

val gprKey =
    providers.gradleProperty("gpr.key").orNull?.takeIf { it.isNotBlank() }
        ?: localProperties.getProperty("gpr.key")?.takeIf { it.isNotBlank() }
        ?: providers.environmentVariable("GITHUB_TOKEN").orNull?.takeIf { it.isNotBlank() }

val limiIrVersionPattern = Regex("""^\s*limiIr\s*=\s*["']([^"']+)["']""")
val limiIrVersion =
    providers
        .fileContents(layout.rootDirectory.file("gradle/libs.versions.toml"))
        .asText
        .orNull
        ?.lineSequence()
        ?.mapNotNull { limiIrVersionPattern.find(it)?.groupValues?.get(1) }
        ?.firstOrNull()

val limiIrReleaseTag =
    providers.gradleProperty("limi.ir.releaseTag").orNull?.takeIf { it.isNotBlank() }
        ?: limiIrVersion?.let { version ->
            if ('-' in version) "sha-${version.substringAfterLast('-')}" else "v$version"
        }

dependencyResolutionManagement {
    repositories {
        mavenLocal {
            content {
                includeGroup("personal.limi")
            }
        }
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        if (gprUser != null && gprKey != null) {
            maven {
                name = "GitHubPackagesLimiIR"
                url = uri("https://maven.pkg.github.com/limi-app/Limi-IR")
                credentials {
                    username = gprUser
                    password = gprKey
                }
                mavenContent {
                    includeGroup("personal.limi")
                }
            }
        }
        if (limiIrReleaseTag != null) {
            ivy {
                name = "GitHubReleasesLimiIR"
                url = uri("https://github.com/limi-app/Limi-IR/releases/download/$limiIrReleaseTag/")
                patternLayout {
                    artifact("[artifact]-[revision].[ext]")
                }
                metadataSources {
                    artifact()
                }
                content {
                    includeGroup("personal.limi")
                }
            }
        }
    }
}

include(":androidApp")
include(":shared")
include(":tear-host")
