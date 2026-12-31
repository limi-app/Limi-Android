package personal.limi.ir

import kotlin.concurrent.Volatile
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import personal.limi.data.rules.RuleConfig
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
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsRuleKeys
import personal.limi.logic.rules.cloud.firefox.FirefoxRuleKeys
import personal.limi.logic.rules.cloud.untracker.UntrackerRuleKeys
import personal.limi.utils.datastore.DataStorePreferences

/** Snapshot of all persisted upstream rule payloads compiled on-device into Rust Limi IR. */
@Serializable
data class IrSourceInputs(
  val revision: Long = 0L,
  val firefoxJson: String = "",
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
 * On-device Limi IR compilation & caching façade backed directly by the cross-platform Rust
 * `Limi-IR` library via [PlatformIrBridge].
 *
 * Rust handles all source compilation, cross-source deduplication, host inverted indexing, and
 * per-source incremental module caching. Switching rule toggles or per-group [RuleOverrides] never
 * triggers recompilation.
 */
object LimiIrEngine {

  private val sharedHandle: Long by lazy { PlatformIrBridge.createEngine() }

  private val clearUrlsGroupsCache =
    RuleDecodeCache<List<IrRuleGroupInfo>>(emptyList()) { raw ->
      compileSource(IrSource.CLEAR_URLS, raw).groups
    }

  private val untrackerGroupsCache =
    RuleDecodeCache<List<IrRuleGroupInfo>>(emptyList()) { raw ->
      compileSource(IrSource.UNTRACKER, raw).groups
    }

  @Volatile private var cachedRuntime: Pair<IrSourceInputs, LimiIrRuntime>? = null

  /** Returns the native Rust Limi IR schema version. */
  fun nativeVersion(): Int = PlatformIrBridge.version()

  /** Compiles a single upstream source payload into a declarative [IrModule] via Rust. */
  fun compileSource(source: IrSource, rawPayload: String = ""): IrModule {
    val json = PlatformIrBridge.compileSource(source.id, rawPayload)
    return limiIrJson.decodeFromString(json)
  }

  /** Links a list of declarative [IrModule]s into a deduplicated [IrBundle] via Rust. */
  fun linkModules(modules: List<IrModule>): IrBundle {
    val modulesJson = limiIrJson.encodeToString(ListSerializer(IrModule.serializer()), modules)
    val bundleJson = PlatformIrBridge.linkModules(modulesJson)
    return limiIrJson.decodeFromString(bundleJson)
  }

  /**
   * Compiles and links a full [IrSourceInputs] snapshot into an [IrBundle] without mutating state.
   */
  fun compileBundle(inputs: IrSourceInputs): IrBundle {
    val handle = PlatformIrBridge.createEngine()
    return try {
      val payload = limiIrJson.encodeToString(inputs.copy(revision = 0L))
      PlatformIrBridge.updateSources(handle, payload)
      limiIrJson.decodeFromString(PlatformIrBridge.exportBundle(handle))
    } finally {
      PlatformIrBridge.destroyEngine(handle)
    }
  }

  /**
   * Returns a cached [LimiIrRuntime] for [inputs], incrementally updating the underlying Rust
   * engine only when [inputs] changes.
   */
  fun getRuntime(inputs: IrSourceInputs): LimiIrRuntime {
    val normalized = inputs.copy(revision = 0L)
    val snapshot = cachedRuntime
    if (snapshot != null && snapshot.first == normalized) return snapshot.second

    val rev = PlatformIrBridge.nextRevision()
    val payload = limiIrJson.encodeToString(normalized.copy(revision = rev))
    PlatformIrBridge.updateSources(sharedHandle, payload)
    val runtime = LimiIrRuntime(handle = sharedHandle, ownsHandle = false)
    cachedRuntime = normalized to runtime
    return runtime
  }

  fun clearUrlsGroups(clearUrlsRaw: String): List<IrRuleGroupInfo> =
    clearUrlsGroupsCache.decode(clearUrlsRaw)

  fun untrackerGroups(untrackerRaw: String): List<IrRuleGroupInfo> =
    untrackerGroupsCache.decode(untrackerRaw)

  suspend fun loadCurrentInputs(): IrSourceInputs =
    IrSourceInputs(
      firefoxStripList =
        DataStorePreferences.getStringSet(FirefoxRuleKeys.QUERY_STRIPPING_STRIP_LIST, emptySet()),
      firefoxAllowList =
        DataStorePreferences.getStringSet(FirefoxRuleKeys.QUERY_STRIPPING_ALLOW_LIST, emptySet()),
      firefoxLastModified =
        DataStorePreferences.getLong(FirefoxRuleKeys.QUERY_STRIPPING_LAST_MODIFIED, 0L)
          .coerceAtLeast(0L),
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
