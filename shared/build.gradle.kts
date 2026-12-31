import java.io.File
import java.util.regex.Pattern
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.testing.Test
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.kotlinMultiplatform)
  alias(libs.plugins.kotlinSerialization)
  alias(libs.plugins.androidMultiplatformLibrary)
  alias(libs.plugins.composeMultiplatform)
  alias(libs.plugins.composeCompiler)
  alias(libs.plugins.ksp)
  alias(libs.plugins.androidx.room)
  alias(libs.plugins.aboutLibraries)
  alias(libs.plugins.spotless)
}

spotless {
  kotlin {
    target("src/**/*.kt", "src/**/*.kts", "*.kt", "*.kts")
    ktfmt().googleStyle()
  }
}

kotlin {
  android {
    namespace = "personal.limi.shared"
    compileSdk {
      version =
        release(libs.versions.android.compileSdk.get().toInt()) {
          minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }
    minSdk = libs.versions.android.minSdk.get().toInt()

    compilerOptions {
      jvmTarget = JvmTarget.JVM_25
      freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    androidResources {
      enable = true
    }

    withHostTest {
      isIncludeAndroidResources = true
    }
  }

  sourceSets {
    commonMain.dependencies {
      implementation(libs.compose.runtime)
      implementation(libs.compose.foundation)
      implementation(libs.compose.material3)
      implementation(libs.compose.material.icons.extended)
      implementation(libs.compose.ui)
      implementation(libs.compose.components.resources)
      implementation(libs.compose.uiToolingPreview)
      implementation(libs.androidx.lifecycle.viewmodelCompose)
      implementation(libs.androidx.lifecycle.runtimeCompose)
      implementation(libs.ktor.client.core)
      implementation(libs.ktor.client.cio)
      implementation(libs.kotlinx.io.core)
      implementation(libs.kotlinx.serialization.json)
      implementation(libs.androidx.datastore)
      implementation(libs.androidx.datastore.preferences)
      implementation(libs.navigation.compose)
      implementation(libs.navigationevent.compose)
      implementation(libs.androidx.room.runtime)
      implementation(libs.androidx.sqlite.bundled)
      implementation(libs.kotlinx.datetime)
      implementation(libs.pangu)
      implementation(libs.kotlincrypto.hash.sha2)
      implementation(libs.aboutlibraries.core)
      implementation(libs.compose.material.symbols)
    }
    androidMain.dependencies {
      implementation(libs.androidx.activity.compose)
      implementation(libs.androidx.activity.ktx)
      implementation(libs.compose.uiToolingPreview)
      implementation(libs.compose.uiTooling)
      implementation(libs.androidx.room.sqlite.wrapper)
      implementation(libs.play.services.code.scanner)
      implementation(libs.kotlinx.coroutines.play.services)
      implementation(libs.androidx.browser)
      implementation(libs.barcode.scanning)
      implementation(libs.limi.ir.android.get().let { "${it.group}:${it.name}:${it.version}@aar" })
    }
    commonTest.dependencies {
      implementation(libs.kotlin.test)
    }
    getByName("androidHostTest").dependencies {
      implementation(project(":tear-host"))
      implementation(libs.limi.ir.host)
    }
  }
}

dependencies {
  androidRuntimeClasspath(libs.compose.uiTooling)
  add("kspAndroid", libs.androidx.room.compiler)
}

room {
  schemaDirectory("$projectDir/schemas")
}

aboutLibraries {
  library {
    exclusionPatterns.add(Pattern.compile("personal\\.limi:.*"))
  }
  export {
    outputPath = file("src/commonMain/composeResources/files/aboutlibraries.json")
  }
}

tasks
  .matching {
    it.name == "generateComposeResClass" || it.name == "copyNonXmlValueResourcesForCommonMain"
  }
  .configureEach {
    dependsOn("exportLibraryDefinitions")
  }

abstract class PrepareTearHostTask : DefaultTask() {
  @get:Classpath abstract val runtimeClasspath: ConfigurableFileCollection

  @get:OutputFile abstract val launcherFile: RegularFileProperty

  @get:Input abstract val mainClass: Property<String>

  @TaskAction
  fun generate() {
    val file = launcherFile.get().asFile
    file.parentFile.mkdirs()
    val cp = runtimeClasspath.files.joinToString(File.pathSeparator) { it.absolutePath }
    val javaBin = File(System.getProperty("java.home"), "bin/java").absolutePath
    file.writeText(
      """
      #!/bin/sh
      exec "$javaBin" --enable-native-access=ALL-UNNAMED -cp "$cp" ${mainClass.get()} "$@"
      """
        .trimIndent() + "\n",
    )
    file.setExecutable(true)
  }
}

tasks.withType<Test>().configureEach { jvmArgs("--enable-native-access=ALL-UNNAMED") }

tasks.register<PrepareTearHostTask>("prepareTearHost") {
  group = "verification"
  description = "Builds the Anomaly Tear Kotlin host launcher for :shared model tests."
  dependsOn("compileAndroidHostTest")
  runtimeClasspath.from(tasks.named<Test>("testAndroidHostTest").map { it.classpath })
  launcherFile.set(layout.buildDirectory.file("tear-host/limi-tear-host"))
  mainClass.set("personal.limi.tear.LimiTearMainKt")
}
