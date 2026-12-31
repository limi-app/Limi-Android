package personal.limi.ir

import kotlin.concurrent.Volatile
import personal.limi.data.rules.RuleConfig
import personal.limi.ir.adapters.BraveIrAdapter
import personal.limi.ir.adapters.BuiltinIrAdapter
import personal.limi.ir.adapters.ClearUrlsIrAdapter
import personal.limi.ir.adapters.FirefoxIrAdapter
import personal.limi.ir.adapters.UntrackerIrAdapter
import personal.limi.ir.adapters.UntrackerRuleKeys
import personal.limi.ir.linker.LimiIrLinker
import personal.limi.ir.model.IrBundle
import personal.limi.ir.model.IrModule
import personal.limi.ir.model.IrRuleGroupInfo
import personal.limi.ir.model.IrSource
import personal.limi.ir.model.RuleOverrides
import personal.limi.ir.model.limiIrJson
import personal.limi.ir.runtime.LimiIrRuntime
import personal.limi.logic.RuleIds
import personal.limi.logic.rules.cloud.RuleDecodeCache
import personal.limi.logic.rules.cloud.brave.CleanUrlsRuleKeys
import personal.limi.logic.rules.cloud.brave.DebounceRuleKeys
import personal.limi.logic.rules.cloud.brave.QueryFilterRuleKeys
import personal.limi.logic.rules.cloud.brave.decodeCleanUrlsRules
import personal.limi.logic.rules.cloud.brave.decodeDebounceRules
import personal.limi.logic.rules.cloud.brave.decodeQueryFilterRules
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsRuleKeys
import personal.limi.logic.rules.cloud.clearurlsxyz.decodeClearUrlsRules
import personal.limi.logic.rules.cloud.firefox.FirefoxRuleKeys
import personal.limi.utils.datastore.DataStorePreferences

/** Snapshot of all persisted upstream rule payloads compiled on-device into Limi IR. */
data class IrSourceInputs(
  val firefoxStripList: Set<String> = emptySet(),
  val firefoxAllowList: Set<String> = emptySet(),
  val firefoxLastModified: Long = 0L,
  val braveCleanUrlsRaw: String = "",
  val braveDebounceRaw: String = "",
  val braveQueryFilterRaw: String = "",
  val clearUrlsRaw: String = "",
  val untrackerRaw: String = "",
)

/**
 * On-device Limi IR compilation & caching façade.
 *
 * Each cloud source is compiled incrementally via per-source [RuleDecodeCache]s, linked via
 * [LimiIrLinker], and indexed once into a reusable [LimiIrRuntime]. Switching toggles or rule-group
 * overrides never triggers recompilation.
 */
object LimiIrEngine {

  private val emptyCleanUrlsModule = IrModule(source = IrSource.BRAVE_CLEAN_URLS)
  private val emptyDebounceModule = IrModule(source = IrSource.BRAVE_DEBOUNCE)
  private val emptyQueryFilterModule = IrModule(source = IrSource.BRAVE_QUERY_FILTER)
  private val emptyClearUrlsModule = IrModule(source = IrSource.CLEAR_URLS)
  private val emptyUntrackerModule = IrModule(source = IrSource.UNTRACKER)

  private val cleanUrlsModuleCache =
    RuleDecodeCache(emptyCleanUrlsModule) { raw ->
      BraveIrAdapter.compileCleanUrls(decodeCleanUrlsRules(raw))
    }

  private val debounceModuleCache =
    RuleDecodeCache(emptyDebounceModule) { raw ->
      BraveIrAdapter.compileDebounce(decodeDebounceRules(raw))
    }

  private val queryFilterModuleCache =
    RuleDecodeCache(emptyQueryFilterModule) { raw ->
      BraveIrAdapter.compileQueryFilter(decodeQueryFilterRules(raw))
    }

  private val clearUrlsModuleCache =
    RuleDecodeCache(emptyClearUrlsModule) { raw ->
      ClearUrlsIrAdapter.compile(decodeClearUrlsRules(raw))
    }

  private val untrackerModuleCache =
    RuleDecodeCache(emptyUntrackerModule) { raw -> UntrackerIrAdapter.compile(raw) }

  @Volatile private var cachedRuntime: Pair<IrSourceInputs, LimiIrRuntime>? = null

  fun compileBundle(inputs: IrSourceInputs): IrBundle {
    val modules =
      buildList<IrModule> {
        add(BuiltinIrAdapter.utmModule)
        add(BuiltinIrAdapter.utmEnhancedModule)
        if (inputs.firefoxStripList.isNotEmpty() || inputs.firefoxAllowList.isNotEmpty()) {
          add(
            FirefoxIrAdapter.compile(
              stripList = inputs.firefoxStripList,
              allowList = inputs.firefoxAllowList,
              lastModified = inputs.firefoxLastModified,
            ),
          )
        }
        val cleanUrls = cleanUrlsModuleCache.decode(inputs.braveCleanUrlsRaw)
        if (cleanUrls.rules.isNotEmpty()) add(cleanUrls)

        val debounce = debounceModuleCache.decode(inputs.braveDebounceRaw)
        if (debounce.rules.isNotEmpty()) add(debounce)

        val queryFilter = queryFilterModuleCache.decode(inputs.braveQueryFilterRaw)
        if (queryFilter.rules.isNotEmpty()) add(queryFilter)

        val clearUrls = clearUrlsModuleCache.decode(inputs.clearUrlsRaw)
        if (clearUrls.rules.isNotEmpty() || clearUrls.groups.isNotEmpty()) add(clearUrls)

        val untracker = untrackerModuleCache.decode(inputs.untrackerRaw)
        if (untracker.rules.isNotEmpty() || untracker.groups.isNotEmpty()) add(untracker)
      }
    return LimiIrLinker.link(modules)
  }

  fun getRuntime(inputs: IrSourceInputs): LimiIrRuntime {
    val snapshot = cachedRuntime
    if (snapshot != null && snapshot.first == inputs) return snapshot.second
    val runtime = LimiIrRuntime(compileBundle(inputs))
    cachedRuntime = inputs to runtime
    return runtime
  }

  fun clearUrlsGroups(clearUrlsRaw: String): List<IrRuleGroupInfo> =
    clearUrlsModuleCache.decode(clearUrlsRaw).groups

  fun untrackerGroups(untrackerRaw: String): List<IrRuleGroupInfo> =
    untrackerModuleCache.decode(untrackerRaw).groups

  suspend fun loadCurrentInputs(): IrSourceInputs =
    IrSourceInputs(
      firefoxStripList =
        DataStorePreferences.getStringSet(FirefoxRuleKeys.QUERY_STRIPPING_STRIP_LIST, emptySet()),
      firefoxAllowList =
        DataStorePreferences.getStringSet(FirefoxRuleKeys.QUERY_STRIPPING_ALLOW_LIST, emptySet()),
      firefoxLastModified =
        DataStorePreferences.getLong(FirefoxRuleKeys.QUERY_STRIPPING_LAST_MODIFIED, 0L),
      braveCleanUrlsRaw = DataStorePreferences.getString(CleanUrlsRuleKeys.RULES, ""),
      braveDebounceRaw = DataStorePreferences.getString(DebounceRuleKeys.RULES, ""),
      braveQueryFilterRaw = DataStorePreferences.getString(QueryFilterRuleKeys.RULES, ""),
      clearUrlsRaw = DataStorePreferences.getString(ClearUrlsRuleKeys.RULES, ""),
      untrackerRaw = DataStorePreferences.getString(UntrackerRuleKeys.RULES, ""),
    )

  suspend fun loadCurrentRuntime(): LimiIrRuntime = getRuntime(loadCurrentInputs())

  fun decodeRuleOverrides(raw: String): RuleOverrides {
    if (raw.isBlank()) return RuleOverrides()
    return runCatching { limiIrJson.decodeFromString<RuleOverrides>(raw) }
      .getOrDefault(RuleOverrides())
  }

  fun encodeRuleOverrides(overrides: RuleOverrides): String = limiIrJson.encodeToString(overrides)

  suspend fun loadRuleOverrides(): RuleOverrides =
    decodeRuleOverrides(DataStorePreferences.getString(RuleIds.RULE_OVERRIDES, ""))

  fun activeMaskFromConfig(config: RuleConfig): Int {
    var mask = 0
    if (config.UTMParams) mask = mask or IrSource.UTM.mask
    if (config.UTMParamsEnhanced) mask = mask or IrSource.UTM_ENHANCED.mask
    if (config.firefoxQueryStripping) mask = mask or IrSource.FIREFOX.mask
    if (config.braveCleanUrls) mask = mask or IrSource.BRAVE_CLEAN_URLS.mask
    if (config.braveDebounce) mask = mask or IrSource.BRAVE_DEBOUNCE.mask
    if (config.braveQueryFilter) mask = mask or IrSource.BRAVE_QUERY_FILTER.mask
    if (config.clearUrls) mask = mask or IrSource.CLEAR_URLS.mask
    if (config.untracker) mask = mask or IrSource.UNTRACKER.mask
    return mask
  }
}
