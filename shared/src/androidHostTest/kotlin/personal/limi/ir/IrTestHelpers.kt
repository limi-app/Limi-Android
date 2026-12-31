package personal.limi.ir

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import personal.limi.ir.model.IrModule
import personal.limi.ir.model.IrSource
import personal.limi.logic.rules.cloud.brave.BraveQueryRule
import personal.limi.logic.rules.cloud.brave.DebounceRule
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsCatalog

private val testRulesJson = Json { encodeDefaults = false }

internal fun compileFirefoxModuleViaRust(
  stripList: Set<String>,
  allowList: Set<String>,
  lastModified: Long = 0L,
): IrModule {
  val payload = buildJsonObject {
    putJsonArray("data") {
      add(
        buildJsonObject {
          putJsonArray("stripList") { stripList.forEach { add(it) } }
          putJsonArray("allowList") { allowList.forEach { add(it) } }
          put("last_modified", lastModified)
        },
      )
    }
  }
    .toString()
  return LimiIrEngine.compileSource(IrSource.FIREFOX, payload)
}

internal fun compileBraveCleanUrlsViaRust(rules: List<BraveQueryRule>): IrModule =
  LimiIrEngine.compileSource(
    IrSource.BRAVE_CLEAN_URLS,
    testRulesJson.encodeToString(ListSerializer(BraveQueryRule.serializer()), rules),
  )

internal fun compileBraveQueryFilterViaRust(rules: List<BraveQueryRule>): IrModule =
  LimiIrEngine.compileSource(
    IrSource.BRAVE_QUERY_FILTER,
    testRulesJson.encodeToString(ListSerializer(BraveQueryRule.serializer()), rules),
  )

internal fun compileBraveDebounceViaRust(rules: List<DebounceRule>): IrModule =
  LimiIrEngine.compileSource(
    IrSource.BRAVE_DEBOUNCE,
    testRulesJson.encodeToString(ListSerializer(DebounceRule.serializer()), rules),
  )

internal fun compileClearUrlsViaRust(catalog: ClearUrlsCatalog): IrModule =
  LimiIrEngine.compileSource(
    IrSource.CLEAR_URLS,
    testRulesJson.encodeToString(ClearUrlsCatalog.serializer(), catalog),
  )
