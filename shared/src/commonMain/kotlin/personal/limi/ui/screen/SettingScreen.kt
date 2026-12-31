package personal.limi.ui.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import limi.shared.generated.resources.Res
import limi.shared.generated.resources.about
import limi.shared.generated.resources.about_limi
import limi.shared.generated.resources.about_limi_version
import limi.shared.generated.resources.cancel
import limi.shared.generated.resources.clear
import limi.shared.generated.resources.confirm
import limi.shared.generated.resources.general
import limi.shared.generated.resources.github_token
import limi.shared.generated.resources.github_token_configured
import limi.shared.generated.resources.github_token_desc
import limi.shared.generated.resources.github_token_dialog_hint
import limi.shared.generated.resources.github_token_not_configured
import limi.shared.generated.resources.github_token_placeholder
import limi.shared.generated.resources.incognito_mode
import limi.shared.generated.resources.incognito_mode_desc
import limi.shared.generated.resources.open_source_license
import limi.shared.generated.resources.open_source_repo
import limi.shared.generated.resources.setting
import limi.shared.generated.resources.use_intent_filter
import limi.shared.generated.resources.use_intent_filter_desc
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import personal.limi.platform.LocalPlatformActions
import personal.limi.ui.MainViewModel
import personal.limi.ui.components.preference.navigation
import personal.limi.ui.components.preference.preferenceLazyGroup
import personal.limi.ui.components.preference.switch

object SettingIds {
  const val INCOGNITO_MODE = "incognito_mode"
  const val USE_INTENT_FILTER = "use_intent_filter"
  const val GITHUB_TOKEN = "github_access_token"
}

private const val OPEN_SOURCE_REPO_URL = "https://github.com/limi-app/Limi-Android"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
@Preview
fun SettingScreen(
  viewModel: MainViewModel = viewModel { MainViewModel() },
  titleResId: StringResource = Res.string.setting,
) {
  val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
  val listState = rememberLazyListState()
  val layoutDirection = LocalLayoutDirection.current
  val platformActions = LocalPlatformActions.current
  val appVersion = platformActions.appVersion

  val githubToken by viewModel.githubToken.collectAsState()
  var showGitHubTokenDialog by remember { mutableStateOf(false) }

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
      )
    },
  ) { innerPadding ->
    val increognitoMode = stringResource(Res.string.incognito_mode)
    val increognitoModeDesc = stringResource(Res.string.incognito_mode_desc)
    val increognitoModeEnabled by viewModel.isIncreognitoModeEnabled.collectAsState()
    val useIntentFilter = stringResource(Res.string.use_intent_filter)
    val useIntentFilterDesc = stringResource(Res.string.use_intent_filter_desc)
    val useIntentFilterEnabled by viewModel.isUsedIntentFilter.collectAsState()
    val githubTokenTitle = stringResource(Res.string.github_token)
    val githubTokenDesc = stringResource(Res.string.github_token_desc)
    val githubTokenStatus =
      if (githubToken.isNotBlank()) {
        stringResource(Res.string.github_token_configured)
      } else {
        stringResource(Res.string.github_token_not_configured)
      }
    val openSourceLicense = stringResource(Res.string.open_source_license)
    val generalTitle = stringResource(Res.string.general)
    val aboutTitle = stringResource(Res.string.about)
    val aboutLimi = stringResource(Res.string.about_limi)
    val aboutLimiVersion = stringResource(Res.string.about_limi_version, appVersion)
    val openSourceRepo = stringResource(Res.string.open_source_repo)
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
      preferenceLazyGroup(generalTitle) {
        switch(
          title = increognitoMode,
          summary = increognitoModeDesc,
          checked = increognitoModeEnabled,
          onCheckedChange = { bool -> viewModel.setIncognitoModeEnabled(bool) },
        )
        switch(
          title = useIntentFilter,
          summary = useIntentFilterDesc,
          checked = useIntentFilterEnabled,
          onCheckedChange = { bool -> viewModel.setUsedIntentFilter(bool) },
        )
        navigation(
          title = githubTokenTitle,
          summary = githubTokenDesc,
          valueText = githubTokenStatus,
          onClick = { showGitHubTokenDialog = true },
        )
      }
      preferenceLazyGroup(aboutTitle) {
        navigation(
          title = aboutLimi,
          summary = aboutLimiVersion,
          showArrow = false,
          onClick = {},
        )
        navigation(
          title = openSourceRepo,
          summary = OPEN_SOURCE_REPO_URL,
          onClick = { platformActions.openUrl(OPEN_SOURCE_REPO_URL) },
        )
        navigation(
          title = openSourceLicense,
          onClick = { platformActions.openOssLicenseMenu() },
        )
      }
      item { Spacer(Modifier.height(8.dp)) }
    }
  }

  if (showGitHubTokenDialog) {
    val tokenState = rememberTextFieldState(initialText = githubToken)
    AlertDialog(
      onDismissRequest = { showGitHubTokenDialog = false },
      title = { Text(text = stringResource(Res.string.github_token)) },
      text = {
        Column {
          Text(
            text = stringResource(Res.string.github_token_dialog_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(modifier = Modifier.height(12.dp))
          TextField(
            state = tokenState,
            placeholder = { Text(stringResource(Res.string.github_token_placeholder)) },
            shape = TextFieldDefaults.roundedShape,
            colors = TextFieldDefaults.tonalColors(),
            lineLimits = TextFieldLineLimits.SingleLine,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      dismissButton = {
        Row {
          if (githubToken.isNotBlank()) {
            TextButton(
              onClick = {
                viewModel.setGitHubToken("")
                showGitHubTokenDialog = false
              },
              shapes = ButtonDefaults.shapes(),
            ) {
              Text(text = stringResource(Res.string.clear))
            }
          }
          TextButton(
            onClick = { showGitHubTokenDialog = false },
            shapes = ButtonDefaults.shapes(),
          ) {
            Text(text = stringResource(Res.string.cancel))
          }
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            viewModel.setGitHubToken(tokenState.text.toString())
            showGitHubTokenDialog = false
          },
          shapes = ButtonDefaults.shapes(),
        ) {
          Text(text = stringResource(Res.string.confirm))
        }
      },
    )
  }
}
