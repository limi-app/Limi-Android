package personal.limi.ui.screen.oss

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mikepenz.aboutlibraries.Libs
import dev.vicart.compose.material.symbols.MaterialSymbol
import dev.vicart.compose.material.symbols.MaterialSymbols
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import limi.shared.generated.resources.Res
import limi.shared.generated.resources.back
import limi.shared.generated.resources.open_source_license
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.stringResource
import personal.limi.platform.LocalPlatformActions

@OptIn(
  ExperimentalMaterial3Api::class,
  ExperimentalResourceApi::class,
)
@Composable
fun OSSLicense(uniqueId: String, finish: () -> Unit) {
  var libraries by remember { mutableStateOf<Libs?>(null) }
  LaunchedEffect(Unit) {
    libraries =
      withContext(Dispatchers.Default) {
        val json = Res.readBytes("files/aboutlibraries.json").decodeToString()
        Libs.Builder().withJson(json).build()
      }
  }
  val library by
    remember(libraries) {
      derivedStateOf {
        libraries?.libraries?.find { it.uniqueId == uniqueId }
      }
    }
  val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
  val listState = rememberLazyListState()
  val layoutDirection = LocalLayoutDirection.current
  val platformActions = LocalPlatformActions.current

  if (libraries != null && library == null) {
    // 数据已加载完成但仍未找到对应库，延迟退出避免在 composition 期间直接 finish
    LaunchedEffect(Unit) { finish() }
  }

  Scaffold(
    modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    topBar = {
      TopAppBar(
        title = { Text(text = stringResource(Res.string.open_source_license)) },
        subtitle = { library?.let { Text(text = it.name, maxLines = 1) } },
        scrollBehavior = scrollBehavior,
        colors =
          TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
          ),
        navigationIcon = {
          IconButton(onClick = finish) {
            Icon(
              imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
              contentDescription = stringResource(Res.string.back),
            )
          }
        },
      )
    },
  ) { innerPadding ->
    val lib = library
    if (lib == null) {
      // 加载中（或即将退出）：显示 loading 占位，避免白屏
      Box(
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        contentAlignment = Alignment.Center,
      ) {
        CircularProgressIndicator()
      }
    } else {
      LazyColumn(
        state = listState,
        modifier =
          Modifier.fillMaxSize()
            .padding(
              start = innerPadding.calculateStartPadding(layoutDirection),
              end = innerPadding.calculateEndPadding(layoutDirection),
              top = innerPadding.calculateTopPadding(),
            )
            .padding(horizontal = 16.dp),
      ) {
        item { Spacer(modifier = Modifier.height(16.dp)) }
        item {
          val url =
            when {
              lib.website != null -> lib.website.toString()
              else -> ""
            }
          if (url.isNotEmpty())
            Card(
              modifier = Modifier.fillMaxWidth().wrapContentHeight().padding(bottom = 16.dp),
              colors =
                CardDefaults.cardColors(
                  containerColor = MaterialTheme.colorScheme.secondaryContainer,
                ),
              border = BorderStroke(0.dp, MaterialTheme.colorScheme.secondaryContainer),
              onClick = {
                if (url.isNotEmpty()) platformActions.openUrl(url)
              },
            ) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                MaterialSymbol.Outlined(
                  icon = MaterialSymbols.LINK_2,
                  tint = MaterialTheme.colorScheme.onSecondaryContainer,
                  weight = FontWeight.Normal,
                  modifier = Modifier.padding(end = 6.dp),
                )
                Text(
                  text = url,
                  style = typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
              }
            }
        }
        item {
          val url =
            when {
              lib.scm?.url != null && lib.scm?.url.toString() != lib.website.toString() ->
                lib.scm?.url.toString()
              else -> ""
            }
          if (url.isNotEmpty())
            Card(
              modifier = Modifier.fillMaxWidth().wrapContentHeight().padding(bottom = 16.dp),
              colors =
                CardDefaults.cardColors(
                  containerColor = MaterialTheme.colorScheme.secondaryContainer,
                ),
              border = BorderStroke(0.dp, MaterialTheme.colorScheme.secondaryContainer),
              onClick = {
                if (url.isNotEmpty()) platformActions.openUrl(url)
              },
            ) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                MaterialSymbol.Outlined(
                  icon = MaterialSymbols.LINK_2,
                  tint = MaterialTheme.colorScheme.onSecondaryContainer,
                  weight = FontWeight.Normal,
                  modifier = Modifier.padding(end = 6.dp),
                )
                Text(
                  text = url,
                  style = typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
              }
            }
        }
        lib.licenses.forEach { license ->
          item {
            if (!license.licenseContent.isNullOrEmpty())
              SelectionContainer {
                Text(
                  text = license.licenseContent ?: "",
                  style = typography.bodyMedium,
                  modifier = Modifier.padding(bottom = 16.dp),
                )
              }
            else if (license.name.isNotEmpty())
              SelectionContainer {
                Text(
                  text = license.name,
                  style = typography.bodyMedium,
                  modifier = Modifier.padding(bottom = 16.dp),
                )
              }
          }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
        item { Spacer(modifier = Modifier.height(innerPadding.calculateBottomPadding())) }
      }
    }
  }
}
