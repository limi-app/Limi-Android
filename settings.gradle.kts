import java.io.File
import java.io.StringReader
import java.net.URI
import java.util.Properties
import java.util.zip.ZipInputStream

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

fun resolvePublicReleaseMavenRepo(version: String, tag: String): File? {
    val localM2Module =
        File(
            System.getProperty("user.home"),
            ".m2/repository/personal/limi/limi-ir/$version/limi-ir-$version.module",
        )
    if (localM2Module.isFile) return null

    val cacheDir = File(gradle.gradleUserHomeDir, "caches/limi-ir-maven/$version")
    val readyMarker = File(cacheDir, ".ready")
    if (readyMarker.isFile) return cacheDir

    val url =
        "https://github.com/limi-app/Limi-IR/releases/download/$tag/limi-ir-kmp-maven-$version.zip"
    return runCatching {
        val tempDir = File(cacheDir.parentFile, "$version.tmp-${System.currentTimeMillis()}")
        tempDir.mkdirs()
        try {
            val destCanonical = tempDir.canonicalFile.toPath()
            URI(url).toURL().openStream().use { raw ->
                ZipInputStream(raw).use { zis ->
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        val outFile = File(tempDir, entry.name)
                        val outPath = outFile.canonicalFile.toPath()
                        require(outPath.startsWith(destCanonical)) {
                            "Blocked unsafe zip entry: ${entry.name}"
                        }
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            outFile.outputStream().use { zis.copyTo(it) }
                        }
                        zis.closeEntry()
                    }
                }
            }
            cacheDir.deleteRecursively()
            if (!tempDir.renameTo(cacheDir)) {
                tempDir.copyRecursively(cacheDir, overwrite = true)
                tempDir.deleteRecursively()
            }
            readyMarker.writeText("$tag\n")
            cacheDir
        } catch (t: Throwable) {
            tempDir.deleteRecursively()
            throw t
        }
    }.getOrNull()
}

val publicReleaseMavenRepo: File? =
    if (gprUser == null && gprKey == null && limiIrVersion != null && limiIrReleaseTag != null) {
        resolvePublicReleaseMavenRepo(limiIrVersion, limiIrReleaseTag)
    } else {
        null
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
        if (publicReleaseMavenRepo != null) {
            maven {
                name = "GitHubReleasesLimiIR"
                url = publicReleaseMavenRepo.toURI()
                mavenContent {
                    includeGroup("personal.limi")
                }
            }
        }
    }
}

include(":androidApp")
include(":shared")
include(":tear-host")
