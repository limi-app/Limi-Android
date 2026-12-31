package personal.limi.ui.share_panel

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.vicart.compose.material.symbols.MaterialSymbol
import dev.vicart.compose.material.symbols.MaterialSymbols
import kotlinx.coroutines.launch
import limi.shared.generated.resources.Res
import limi.shared.generated.resources.app_name
import limi.shared.generated.resources.confirm
import limi.shared.generated.resources.copy
import limi.shared.generated.resources.discard_and_back
import limi.shared.generated.resources.edit_original_text
import limi.shared.generated.resources.edit_original_text_placeholder
import limi.shared.generated.resources.input_string_is_empty
import limi.shared.generated.resources.processing_results
import limi.shared.generated.resources.share
import org.jetbrains.compose.resources.stringResource
import personal.limi.platform.LocalPlatformActions

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Preview
fun SharePanel(
  viewModel: SharePanelViewModel = viewModel { SharePanelViewModel() },
  onActivityClose: () -> Unit = {},
) {
  val sheetState =
    rememberBottomSheetState(
      initialValue = SheetValue.Hidden,
      enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
  val coroutineScope = rememberCoroutineScope()
  var showBottomSheet by remember { mutableStateOf(true) }
  val platformActions = LocalPlatformActions.current
  val urlListScrollState = rememberScrollState()
  val editTextState = rememberTextFieldState(initialText = viewModel.originalText ?: "")

  LaunchedEffect(Unit) { showBottomSheet = true }

  LaunchedEffect(showBottomSheet) { if (!showBottomSheet) onActivityClose() }

  if (showBottomSheet)
    ModalBottomSheet(
      onDismissRequest = { showBottomSheet = false },
      sheetState = sheetState,
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Text(
          text = stringResource(Res.string.app_name),
          style = MaterialTheme.typography.titleLarge,
          textAlign = TextAlign.Center,
          modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        )

        AnimatedContent(
          targetState = viewModel.isEditing,
          transitionSpec = {
            val slide =
              if (!targetState)
                slideInHorizontally(
                  initialOffsetX = { fullWidth -> fullWidth },
                  animationSpec = tween(durationMillis = 300),
                ) togetherWith
                  slideOutHorizontally(
                    targetOffsetX = { fullWidth -> -fullWidth },
                    animationSpec = tween(durationMillis = 300),
                  )
              else
                slideInHorizontally(
                  initialOffsetX = { fullWidth -> -fullWidth },
                  animationSpec = tween(durationMillis = 300),
                ) togetherWith
                  slideOutHorizontally(
                    targetOffsetX = { fullWidth -> fullWidth },
                    animationSpec = tween(durationMillis = 300),
                  )
            slide using
              SizeTransform(clip = false) { _, _ ->
                spring(
                  dampingRatio = Spring.DampingRatioNoBouncy,
                  stiffness = Spring.StiffnessMediumLow,
                )
              }
          },
          label = "EditTransition",
        ) { editing ->
          if (editing) {
            val currentText = editTextState.text.toString()
            EditingContent(
              editTextState = editTextState,
              onCancel = { viewModel.isEditing = false },
              isCancelEnabled = !viewModel.originalText.isNullOrBlank(),
              onConfirm = {
                viewModel.updateAndProcessText(currentText)
                viewModel.isEditing = false
              },
              isConfirmEnabled =
                currentText.isNotBlank() &&
                  (currentText != viewModel.originalText || viewModel.originalText.isNullOrBlank()),
            )
          } else
            ProcessingContent(
              viewModel = viewModel,
              urlListScrollState = urlListScrollState,
              onStartEdit = {
                editTextState.setTextAndPlaceCursorAtEnd(viewModel.originalText ?: "")
                viewModel.isEditing = true
              },
              onCopyUrl = { coroutineScope.launch { platformActions.copyText(it) } },
              onShare = { viewModel.shareText(platformActions) },
              onCopy = { viewModel.copyText(platformActions) },
            )
        }
      }
    }
}

@Composable
private fun EditingContent(
  editTextState: TextFieldState,
  onCancel: () -> Unit,
  isCancelEnabled: Boolean,
  onConfirm: () -> Unit,
  isConfirmEnabled: Boolean,
) {
  val focusManager = LocalFocusManager.current
  Column(
    modifier =
      Modifier.fillMaxWidth().padding(top = 8.dp, end = 16.dp, start = 16.dp, bottom = 16.dp),
  ) {
    TextField(
      state = editTextState,
      label = { Text(stringResource(Res.string.edit_original_text)) },
      placeholder = { Text(stringResource(Res.string.edit_original_text_placeholder)) },
      shape = TextFieldDefaults.roundedShape,
      colors = TextFieldDefaults.tonalColors(),
      modifier = Modifier.fillMaxWidth(),
      textStyle = MaterialTheme.typography.bodyMedium,
      lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 6),
    )

    Row(
      modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      FilledTonalButton(
        modifier = Modifier.weight(1f).padding(end = 8.dp),
        shapes = ButtonDefaults.shapes(),
        onClick = {
          focusManager.clearFocus()
          onCancel()
        },
        enabled = isCancelEnabled,
        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
      ) {
        MaterialSymbol.Outlined(
          icon = MaterialSymbols.CLOSE,
          size = ButtonDefaults.IconSize,
          weight = FontWeight.Normal,
        )
        Spacer(Modifier.size(ButtonDefaults.IconSpacing))
        Text(stringResource(Res.string.discard_and_back))
      }
      Button(
        modifier = Modifier.weight(1f).padding(start = 8.dp),
        shapes = ButtonDefaults.shapes(),
        onClick = {
          focusManager.clearFocus()
          onConfirm()
        },
        enabled = isConfirmEnabled,
        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
      ) {
        MaterialSymbol.Outlined(
          icon = MaterialSymbols.CHECK,
          size = ButtonDefaults.IconSize,
          weight = FontWeight.Normal,
        )
        Spacer(Modifier.size(ButtonDefaults.IconSpacing))
        Text(stringResource(Res.string.confirm))
      }
    }
  }
}

@Composable
private fun ProcessingContent(
  viewModel: SharePanelViewModel,
  urlListScrollState: ScrollState,
  onStartEdit: () -> Unit,
  onCopyUrl: (String) -> Unit,
  onShare: () -> Unit,
  onCopy: () -> Unit,
) {
  var displayedUrlList by remember { mutableStateOf(viewModel.processedUrlList) }
  if (viewModel.processedUrlList.isNotEmpty()) {
    displayedUrlList = viewModel.processedUrlList
  }
  val showUrlList = !viewModel.isProcessing && viewModel.processedUrlList.isNotEmpty()

  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    EditCard(onClick = onStartEdit)

    ResultCard(viewModel = viewModel)

    AnimatedVisibility(
      visible = showUrlList,
      enter =
        expandVertically(
          animationSpec =
            spring(
              dampingRatio = Spring.DampingRatioNoBouncy,
              stiffness = Spring.StiffnessMediumLow,
            ),
          expandFrom = Alignment.Top,
        ) +
          fadeIn(
            animationSpec =
              tween(durationMillis = 240, delayMillis = 70, easing = FastOutSlowInEasing),
          ),
      exit =
        shrinkVertically(
          animationSpec =
            spring(
              dampingRatio = Spring.DampingRatioNoBouncy,
              stiffness = Spring.StiffnessMedium,
            ),
          shrinkTowards = Alignment.Top,
        ) + fadeOut(animationSpec = tween(durationMillis = 120, easing = LinearOutSlowInEasing)),
    ) {
      UrlListRow(
        urlList = displayedUrlList,
        scrollState = urlListScrollState,
        onCopyUrl = onCopyUrl,
      )
    }

    ActionButtonsRow(
      isEnabled = isButtonEnabled(viewModel),
      onShare = onShare,
      onCopy = onCopy,
    )
  }
}

@Composable
private fun EditCard(onClick: () -> Unit) {
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
    onClick = onClick,
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      MaterialSymbol.Outlined(
        icon = MaterialSymbols.ARROW_BACK_IOS_NEW,
        size = ButtonDefaults.ExtraSmallIconSize * 0.8f,
        weight = FontWeight.Normal,
        modifier = Modifier.padding(end = 3.dp),
      )
      Text(
        text = stringResource(Res.string.edit_original_text),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(start = 4.dp),
      )
    }
  }
}

private enum class ResultCardState {
  Loading,
  Empty,
  Content,
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ResultCard(viewModel: SharePanelViewModel) {
  val scrollState = rememberScrollState()
  val cardState =
    when {
      viewModel.isProcessing -> ResultCardState.Loading
      viewModel.isEmpty -> ResultCardState.Empty
      else -> ResultCardState.Content
    }

  // 只有当文本可以滚动时才消费滚动事件和 fling 事件
  val nestedScrollConnection = remember {
    object : NestedScrollConnection {
      override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
      ): Offset {
        return if (scrollState.canScrollForward || scrollState.canScrollBackward) available
        else Offset.Zero
      }

      override suspend fun onPostFling(
        consumed: Velocity,
        available: Velocity,
      ): Velocity {
        return if (scrollState.canScrollForward || scrollState.canScrollBackward) available
        else Velocity.Zero
      }
    }
  }

  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
    onClick = {},
  ) {
    AnimatedContent(
      targetState = cardState,
      transitionSpec = {
        val enter =
          fadeIn(
            animationSpec =
              tween(durationMillis = 220, delayMillis = 60, easing = FastOutSlowInEasing),
          ) +
            scaleIn(
              initialScale = 0.98f,
              animationSpec =
                tween(durationMillis = 220, delayMillis = 60, easing = FastOutSlowInEasing),
            )
        val exit =
          fadeOut(
            animationSpec = tween(durationMillis = 120, easing = LinearOutSlowInEasing),
          ) +
            scaleOut(
              targetScale = 0.94f,
              animationSpec = tween(durationMillis = 120, easing = LinearOutSlowInEasing),
            )
        (enter togetherWith exit) using
          SizeTransform(clip = true) { _, _ ->
            spring(
              dampingRatio = Spring.DampingRatioNoBouncy,
              stiffness = Spring.StiffnessMediumLow,
            )
          }
      },
      label = "ResultCardTransition",
    ) { state ->
      when (state) {
        ResultCardState.Loading -> {
          Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.Center,
          ) {
            LoadingIndicator()
          }
        }
        ResultCardState.Empty -> {
          Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text(
              text = stringResource(Res.string.input_string_is_empty),
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.fillMaxWidth(),
              textAlign = TextAlign.Center,
            )
          }
        }
        ResultCardState.Content -> {
          Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text(
              text = stringResource(Res.string.processing_results),
              style = MaterialTheme.typography.labelMedium,
              modifier = Modifier.padding(bottom = 4.dp),
            )
            Box(
              modifier =
                Modifier.fillMaxWidth().heightIn(max = 170.dp).nestedScroll(nestedScrollConnection),
            ) {
              Text(
                text = viewModel.processedText ?: "",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth().verticalScroll(scrollState),
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun UrlListRow(
  urlList: List<String>,
  scrollState: ScrollState,
  onCopyUrl: (String) -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp).horizontalScroll(scrollState),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Spacer(Modifier.size(width = 8.dp, height = 0.dp))
    if (urlList.size > 1) {
      for (url in urlList) {
        UrlCard(
          url = url,
          onCopyUrl = onCopyUrl,
        )
      }
    } else if (urlList.size == 1) {
      UrlCard(
        url = urlList.first(),
        onCopyUrl = onCopyUrl,
      )
    }
    Spacer(Modifier.size(width = 8.dp, height = 0.dp))
  }
}

@Composable
private fun UrlCard(
  url: String,
  onCopyUrl: (String) -> Unit,
) {
  CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
    Card(
      colors =
        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
      modifier = Modifier.padding(start = 8.dp, end = 8.dp),
      onClick = { onCopyUrl(url) },
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        MaterialSymbol.Outlined(
          icon = MaterialSymbols.CONTENT_COPY,
          size = ButtonDefaults.IconSize,
          weight = FontWeight.Normal,
          modifier = Modifier.padding(end = 4.dp),
        )
        Text(
          text = url,
          style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(start = 4.dp),
        )
      }
    }
  }
}

@Composable
private fun ActionButtonsRow(
  isEnabled: Boolean,
  onShare: () -> Unit,
  onCopy: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    FilledTonalButton(
      modifier = Modifier.weight(1f).padding(end = 8.dp),
      shapes = ButtonDefaults.shapes(),
      onClick = onShare,
      enabled = isEnabled,
      contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
    ) {
      MaterialSymbol.Outlined(
        icon = MaterialSymbols.SHARE,
        size = ButtonDefaults.IconSize,
        weight = FontWeight.Normal,
      )
      Spacer(Modifier.size(ButtonDefaults.IconSpacing))
      Text(stringResource(Res.string.share))
    }
    FilledTonalButton(
      modifier = Modifier.weight(1f).padding(start = 8.dp),
      shapes = ButtonDefaults.shapes(),
      onClick = onCopy,
      enabled = isEnabled,
      contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
    ) {
      MaterialSymbol.Outlined(
        icon = MaterialSymbols.CONTENT_COPY,
        size = ButtonDefaults.IconSize,
        weight = FontWeight.Normal,
      )
      Spacer(Modifier.size(ButtonDefaults.IconSpacing))
      Text(stringResource(Res.string.copy))
    }
  }
}

@Composable
private fun isButtonEnabled(viewModel: SharePanelViewModel): Boolean =
  !viewModel.isEmpty && !viewModel.isProcessing && !viewModel.isNotHasUrls && !viewModel.isError
