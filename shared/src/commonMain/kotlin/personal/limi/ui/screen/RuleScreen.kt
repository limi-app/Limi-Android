package personal.limi.ui.screen

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.darkokoa.pangu.Pangu
import dev.vicart.compose.material.symbols.MaterialSymbol
import dev.vicart.compose.material.symbols.MaterialSymbols
import limi.shared.generated.resources.Res
import limi.shared.generated.resources.brave_clean_urls_rule
import limi.shared.generated.resources.brave_debounce_rule
import limi.shared.generated.resources.brave_query_filter_rule
import limi.shared.generated.resources.clear_urls_rule
import limi.shared.generated.resources.cloud_rules_group
import limi.shared.generated.resources.cloud_rules_not_synced
import limi.shared.generated.resources.cloud_rules_version
import limi.shared.generated.resources.confirm
import limi.shared.generated.resources.firefox_query_stripping_rule
import limi.shared.generated.resources.local_rules_group
import limi.shared.generated.resources.rule
import limi.shared.generated.resources.rule_groups_enabled_summary
import limi.shared.generated.resources.sync_rules_failed_message
import limi.shared.generated.resources.sync_rules_failed_title
import limi.shared.generated.resources.unknown
import limi.shared.generated.resources.untracker_rule
import limi.shared.generated.resources.utm_enhanced_rule
import limi.shared.generated.resources.utm_enhanced_rule_desc
import limi.shared.generated.resources.utm_rule
import limi.shared.generated.resources.utm_rule_desc
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import personal.limi.ir.model.IrSource
import personal.limi.platform.LocalPlatformActions
import personal.limi.platform.PlatformDateTimeFormatter
import personal.limi.ui.MainViewModel
import personal.limi.ui.components.preference.preferenceLazyGroup
import personal.limi.ui.components.preference.switch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RuleScreen(
  viewModel: MainViewModel = viewModel { MainViewModel() },
  titleResId: StringResource = Res.string.rule,
) {
  val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
  val listState = rememberLazyListState()
  val layoutDirection = LocalLayoutDirection.current
  val platformActions = LocalPlatformActions.current

  val utmRuleTitle = stringResource(Res.string.utm_rule)
  val utmRuleDesc = stringResource(Res.string.utm_rule_desc)
  val utmRuleEnabled by viewModel.isUTMParamsRuleEnabled.collectAsState()
  val utmEnhancedTitle = stringResource(Res.string.utm_enhanced_rule)
  val utmEnhancedDesc = stringResource(Res.string.utm_enhanced_rule_desc)
  val utmEnhancedEnabled by viewModel.isUTMParamsEnhancedRuleEnabled.collectAsState()
  val localRulesList =
    listOf(
      SwitchPreferenceItem(
        title = utmRuleTitle,
        summary = utmRuleDesc,
        checked = utmRuleEnabled,
        onCheckedChange = { bool -> viewModel.setUTMParamsRuleEnabled(bool) },
      ),
      SwitchPreferenceItem(
        title = utmEnhancedTitle,
        summary = utmEnhancedDesc,
        checked = utmEnhancedEnabled,
        onCheckedChange = { bool -> viewModel.setUTMParamsEnhancedRuleEnabled(bool) },
      ),
    )

  val isSyncing by viewModel.isSyncingCloudRules.collectAsState()
  val cloudRulesSyncFailed by viewModel.cloudRulesSyncFailed.collectAsState()
  val cloudRulesSyncErrorMessage by viewModel.cloudRulesSyncErrorMessage.collectAsState()

  val firefoxRuleEnabled by viewModel.isFirefoxQueryStrippingRuleEnabled.collectAsState()
  val braveCleanUrlsEnabled by viewModel.isBraveCleanUrlsRuleEnabled.collectAsState()
  val braveDebounceEnabled by viewModel.isBraveDebounceRuleEnabled.collectAsState()
  val braveQueryFilterEnabled by viewModel.isBraveQueryFilterRuleEnabled.collectAsState()
  val clearUrlsEnabled by viewModel.isClearUrlsRuleEnabled.collectAsState()
  val untrackerEnabled by viewModel.isUntrackerRuleEnabled.collectAsState()

  val cloudRulesVersionTime by viewModel.cloudRulesVersionTime.collectAsState()
  val braveCleanUrlsVersionHash by viewModel.braveCleanUrlsVersionHash.collectAsState()
  val braveDebounceVersionHash by viewModel.braveDebounceVersionHash.collectAsState()
  val braveQueryFilterVersionHash by viewModel.braveQueryFilterVersionHash.collectAsState()
  val clearUrlsVersionHash by viewModel.clearUrlsVersionHash.collectAsState()
  val untrackerVersionHash by viewModel.untrackerVersionHash.collectAsState()

  val clearUrlsGroups by viewModel.clearUrlsGroups.collectAsState()
  val untrackerGroups by viewModel.untrackerGroups.collectAsState()
  val ruleOverrides by viewModel.ruleOverrides.collectAsState()

  val unknownText = stringResource(Res.string.unknown)

  val clearUrlsSupported = clearUrlsGroups.filter { it.supported }
  val clearUrlsEnabledGroupCount = clearUrlsSupported.count {
    ruleOverrides.isGroupEnabled(it.sourceId, it.groupKey, it.defaultEnabled)
  }
  val untrackerSupported = untrackerGroups.filter { it.supported }
  val untrackerEnabledGroupCount = untrackerSupported.count {
    ruleOverrides.isGroupEnabled(it.sourceId, it.groupKey, it.defaultEnabled)
  }

  val cloudRuleSpecs =
    listOf(
      CloudRuleSpec(
        titleResId = Res.string.firefox_query_stripping_rule,
        enabled = firefoxRuleEnabled,
        versionSummary =
          if (cloudRulesVersionTime > 0L) {
            stringResource(
              Res.string.cloud_rules_version,
              Pangu.spacingText(
                PlatformDateTimeFormatter.formatEpochMillis(cloudRulesVersionTime, unknownText),
              ),
            )
          } else {
            null
          },
        onCheckedChange = { bool -> viewModel.setFirefoxQueryStrippingRuleEnabled(bool) },
      ),
      CloudRuleSpec(
        titleResId = Res.string.brave_clean_urls_rule,
        enabled = braveCleanUrlsEnabled,
        versionSummary =
          braveCleanUrlsVersionHash
            .takeIf { it.isNotBlank() }
            ?.let { stringResource(Res.string.cloud_rules_version, it.take(8)) },
        onCheckedChange = { bool -> viewModel.setBraveCleanUrlsRuleEnabled(bool) },
      ),
      CloudRuleSpec(
        titleResId = Res.string.brave_query_filter_rule,
        enabled = braveQueryFilterEnabled,
        versionSummary =
          braveQueryFilterVersionHash
            .takeIf { it.isNotBlank() }
            ?.let { stringResource(Res.string.cloud_rules_version, it.take(8)) },
        onCheckedChange = { bool -> viewModel.setBraveQueryFilterRuleEnabled(bool) },
      ),
      CloudRuleSpec(
        titleResId = Res.string.brave_debounce_rule,
        enabled = braveDebounceEnabled,
        versionSummary =
          braveDebounceVersionHash
            .takeIf { it.isNotBlank() }
            ?.let { stringResource(Res.string.cloud_rules_version, it.take(8)) },
        onCheckedChange = { bool -> viewModel.setBraveDebounceRuleEnabled(bool) },
      ),
      CloudRuleSpec(
        titleResId = Res.string.clear_urls_rule,
        enabled = clearUrlsEnabled,
        versionSummary =
          clearUrlsVersionHash
            .takeIf { it.isNotBlank() }
            ?.let { hash ->
              val base = stringResource(Res.string.cloud_rules_version, hash.take(8))
              if (clearUrlsSupported.isNotEmpty()) {
                val groupPart =
                  stringResource(
                    Res.string.rule_groups_enabled_summary,
                    clearUrlsEnabledGroupCount,
                    clearUrlsSupported.size,
                  )
                "$base · $groupPart"
              } else {
                base
              }
            },
        onCheckedChange = { bool -> viewModel.setClearUrlsRuleEnabled(bool) },
        onClick =
          if (clearUrlsGroups.isNotEmpty()) {
            { platformActions.openRuleGroups(IrSource.CLEAR_URLS.id) }
          } else {
            null
          },
      ),
      CloudRuleSpec(
        titleResId = Res.string.untracker_rule,
        enabled = untrackerEnabled,
        versionSummary =
          untrackerVersionHash
            .takeIf { it.isNotBlank() }
            ?.let { hash ->
              val base = stringResource(Res.string.cloud_rules_version, hash.take(8))
              if (untrackerSupported.isNotEmpty()) {
                val groupPart =
                  stringResource(
                    Res.string.rule_groups_enabled_summary,
                    untrackerEnabledGroupCount,
                    untrackerSupported.size,
                  )
                "$base · $groupPart"
              } else {
                base
              }
            },
        onCheckedChange = { bool -> viewModel.setUntrackerRuleEnabled(bool) },
        onClick =
          if (untrackerGroups.isNotEmpty()) {
            { platformActions.openRuleGroups(IrSource.UNTRACKER.id) }
          } else {
            null
          },
      ),
    )
  val cloudRulesEnabled = cloudRuleSpecs.any { it.enabled }
  val cloudRulesList = cloudRuleSpecs.map { spec ->
    SwitchPreferenceItem(
      title = stringResource(spec.titleResId),
      summary = spec.versionSummary ?: stringResource(Res.string.cloud_rules_not_synced),
      checked = spec.enabled,
      onCheckedChange = spec.onCheckedChange,
      onClick = spec.onClick,
    )
  }

  Scaffold(
    modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    topBar = {
      TopAppBar(
        title = { Text(text = stringResource(titleResId)) },
        scrollBehavior = scrollBehavior,
        colors =
          TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
          ),
        actions = {
          if (cloudRulesEnabled) {
            IconButton(
              onClick = { viewModel.syncCloudRules() },
              shapes = IconButtonDefaults.shapes(),
              enabled = !isSyncing,
            ) {
              if (!isSyncing) MaterialSymbol.Outlined(icon = MaterialSymbols.SYNC)
              else ContainedLoadingIndicator()
            }
          }
        },
      )
    },
  ) { innerPadding ->
    val localRulesGroupTitle = stringResource(Res.string.local_rules_group)
    val cloudRulesGroupTitle = stringResource(Res.string.cloud_rules_group)
    LazyColumn(
      state = listState,
      modifier =
        Modifier.fillMaxSize()
          .padding(
            start = innerPadding.calculateStartPadding(layoutDirection),
            end = innerPadding.calculateEndPadding(layoutDirection),
            top = innerPadding.calculateTopPadding(),
          ),
    ) {
      preferenceLazyGroup(localRulesGroupTitle) {
        localRulesList.forEach { item ->
          switch(
            title = item.title,
            summary = item.summary,
            checked = item.checked,
            onCheckedChange = item.onCheckedChange,
          )
        }
      }
      preferenceLazyGroup(cloudRulesGroupTitle) {
        cloudRulesList.forEach { item ->
          switch(
            title = item.title,
            summary = item.summary,
            checked = item.checked,
            onCheckedChange = item.onCheckedChange,
            onClick = item.onClick,
          )
        }
      }
      item { Spacer(Modifier.height(8.dp)) }
    }
  }

  if (cloudRulesSyncFailed) {
    AlertDialog(
      onDismissRequest = { viewModel.dismissCloudRulesSyncError() },
      title = { Text(text = stringResource(Res.string.sync_rules_failed_title)) },
      text = {
        val message = cloudRulesSyncErrorMessage
        Text(
          text =
            message?.takeIf { it.isNotBlank() }
              ?: stringResource(Res.string.sync_rules_failed_message),
        )
      },
      confirmButton = {
        TextButton(
          onClick = { viewModel.dismissCloudRulesSyncError() },
          shapes = ButtonDefaults.shapes(),
        ) {
          Text(text = stringResource(Res.string.confirm))
        }
      },
    )
  }
}

data class SwitchPreferenceItem(
  val title: String,
  val summary: String? = null,
  val checked: Boolean,
  val onCheckedChange: (Boolean) -> Unit,
  val onClick: (() -> Unit)? = null,
)

data class CloudRuleSpec(
  val titleResId: StringResource,
  val enabled: Boolean,
  val versionSummary: String?,
  val onCheckedChange: (Boolean) -> Unit,
  val onClick: (() -> Unit)? = null,
)
