package personal.limi.ir

import java.io.File

internal object UntrackerTestFixture {
  private const val RESOURCE_PATH = "untracker/BuiltinRuleList.kt"

  fun loadRealBuiltinRuleList(): String {
    javaClass.classLoader?.getResourceAsStream(RESOURCE_PATH)?.let { stream ->
      return stream.bufferedReader().use { it.readText() }
    }
    val candidates =
      listOf(
        File("src/androidHostTest/resources/$RESOURCE_PATH"),
        File("shared/src/androidHostTest/resources/$RESOURCE_PATH"),
      )
    val file =
      candidates.firstOrNull { it.isFile }
        ?: error(
          "Missing test fixture $RESOURCE_PATH in classpath or ${candidates.map { it.path }}",
        )
    return file.readText()
  }
}
