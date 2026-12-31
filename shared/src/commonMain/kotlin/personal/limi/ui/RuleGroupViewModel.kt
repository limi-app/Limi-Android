package personal.limi.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import personal.limi.ir.LimiIrEngine
import personal.limi.ir.model.IrRuleGroupInfo
import personal.limi.ir.model.IrSource
import personal.limi.ir.model.RuleOverrides
import personal.limi.logic.RuleIds
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsRuleKeys
import personal.limi.logic.rules.cloud.untracker.UntrackerRuleKeys
import personal.limi.utils.asState
import personal.limi.utils.datastore.DataStorePreferences

class RuleGroupViewModel(private val sourceId: String) : ViewModel() {

  val groups: StateFlow<List<IrRuleGroupInfo>> =
    when (sourceId) {
        IrSource.CLEAR_URLS.id ->
          DataStorePreferences.getStringFlow(ClearUrlsRuleKeys.RULES, "").map { raw ->
            LimiIrEngine.clearUrlsGroups(raw)
          }
        IrSource.UNTRACKER.id ->
          DataStorePreferences.getStringFlow(UntrackerRuleKeys.RULES, "").map { raw ->
            LimiIrEngine.untrackerGroups(raw)
          }
        else -> DataStorePreferences.getStringFlow(ClearUrlsRuleKeys.RULES, "").map { emptyList() }
      }
      .flowOn(Dispatchers.Default)
      .asState(viewModelScope, emptyList())

  val ruleOverrides: StateFlow<RuleOverrides> =
    DataStorePreferences.getStringFlow(RuleIds.RULE_OVERRIDES, "")
      .map { raw -> LimiIrEngine.decodeRuleOverrides(raw) }
      .asState(viewModelScope, RuleOverrides())

  fun setRuleGroupEnabled(group: IrRuleGroupInfo, enabled: Boolean) {
    if (!group.supported) return
    val updated =
      ruleOverrides.value.withGroupEnabled(
        sourceId = group.sourceId,
        groupKey = group.groupKey,
        defaultEnabled = group.defaultEnabled,
        enabled = enabled,
      )
    persistRuleOverrides(updated)
  }

  fun setAllRuleGroupsEnabled(enabled: Boolean) {
    val current = groups.value
    if (current.isEmpty()) return
    persistRuleOverrides(ruleOverrides.value.setAllGroupsForSource(current, enabled))
  }

  fun resetRuleGroups() {
    persistRuleOverrides(ruleOverrides.value.resetSource(sourceId))
  }

  private fun persistRuleOverrides(overrides: RuleOverrides) {
    DataStorePreferences.putStringSync(
      RuleIds.RULE_OVERRIDES,
      LimiIrEngine.encodeRuleOverrides(overrides),
    )
  }
}
