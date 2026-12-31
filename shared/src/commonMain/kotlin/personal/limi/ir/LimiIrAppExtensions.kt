package personal.limi.ir

import personal.limi.data.rules.RuleConfig
import personal.limi.ir.model.IrSource
import personal.limi.ir.model.RuleOverrides
import personal.limi.ir.runtime.LimiIrRuntime
import personal.limi.logic.RuleIds
import personal.limi.logic.rules.cloud.brave.CleanUrlsRuleKeys
import personal.limi.logic.rules.cloud.brave.DebounceRuleKeys
import personal.limi.logic.rules.cloud.brave.QueryFilterRuleKeys
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsRuleKeys
import personal.limi.logic.rules.cloud.firefox.FirefoxRuleKeys
import personal.limi.logic.rules.cloud.untracker.UntrackerRuleKeys
import personal.limi.utils.datastore.DataStorePreferences

/** Loads the persisted cloud rule payloads from DataStore into a [LimiIrEngine] snapshot. */
suspend fun LimiIrEngine.loadCurrentInputs(): IrSourceInputs =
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

/** Loads current DataStore rule snapshots and returns the cached incremental [LimiIrRuntime]. */
suspend fun LimiIrEngine.loadCurrentRuntime(): LimiIrRuntime = getRuntime(loadCurrentInputs())

/** Loads the user's persisted per-group [RuleOverrides] from DataStore. */
suspend fun LimiIrEngine.loadRuleOverrides(): RuleOverrides =
  decodeRuleOverrides(DataStorePreferences.getString(RuleIds.RULE_OVERRIDES, ""))

/** Converts app [RuleConfig] toggles into the Rust [IrSource] active bitmask. */
fun LimiIrEngine.activeMaskFromConfig(config: RuleConfig): Int {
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
