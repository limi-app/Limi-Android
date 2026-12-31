package personal.limi.ui.share_panel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import limi.shared.generated.resources.Res
import limi.shared.generated.resources.no_links_found
import limi.shared.generated.resources.no_qr_code_found
import limi.shared.generated.resources.processing_error
import org.jetbrains.compose.resources.getString
import personal.limi.data.model.LimiHistoryEntity
import personal.limi.logic.processUrl
import personal.limi.platform.LimiPlatformActions
import personal.limi.platform.ioDispatcher
import personal.limi.ui.screen.SettingIds
import personal.limi.utils.DatabaseHolder
import personal.limi.utils.datastore.DataStorePreferences
import personal.limi.utils.extractUrlList
import personal.limi.utils.replaceExtractedUrls
import personal.limi.utils.room.LimiHistoryDao

class SharePanelViewModel : ViewModel() {
  var isProcessing by mutableStateOf(false)
    private set

  var processedText by mutableStateOf<String?>(null)
    private set

  var processedUrlList by mutableStateOf<List<String>>(emptyList())
    private set

  var originalText by mutableStateOf<String?>("")
    private set

  var isEmpty by mutableStateOf(false)
    private set

  var isNotHasUrls by mutableStateOf(false)
    private set

  var isError by mutableStateOf(false)
    private set

  var isEditing by mutableStateOf(false)

  private val dao: LimiHistoryDao = DatabaseHolder.database.getLimiHistoryDao()
  private var processJob: Job? = null
  private var processGeneration: Long = 0L

  /**
   * 初始化并开始处理文本
   *
   * @param text 要处理的文本
   */
  fun initializeWithText(text: String? = null, isEditingMode: Boolean = false) {
    processJob?.cancel()
    processJob = null
    processGeneration++
    isProcessing = false
    isEmpty = false
    isNotHasUrls = false
    isError = false
    if (isEditingMode) isEditing = true
    else {
      originalText = text
      processText(text)
    }
  }

  /**
   * 初始化并开始通过平台扫描器解析图片中的二维码
   *
   * @param scanImage 平台侧图片二维码扫描挂起回调
   */
  fun initializeWithImage(scanImage: suspend () -> List<String>) {
    processJob?.cancel()
    processJob = null
    val generation = ++processGeneration
    isProcessing = true
    isEmpty = false
    isNotHasUrls = false
    isError = false
    isEditing = false

    processJob = viewModelScope.launch {
      try {
        val qrCodeResults = withContext(ioDispatcher) { scanImage() }
        val resultText =
          if (qrCodeResults.isNotEmpty()) qrCodeResults.joinToString("\n")
          else getString(Res.string.no_qr_code_found)
        if (generation != processGeneration) return@launch
        originalText = resultText
        processJob = null
        processText(resultText)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (generation == processGeneration) {
          isProcessing = false
          isError = true
          processedText = getString(Res.string.processing_error, e.message ?: "")
        }
      }
    }
  }

  /** 更新原始文本并处理 */
  fun updateAndProcessText(text: String) {
    originalText = text
    processText(text)
  }

  /** 复制处理后的文本 */
  fun copyText(platformActions: LimiPlatformActions) {
    val text = processedText
    if (text.isNullOrBlank()) return
    viewModelScope.launch { platformActions.copyText(text) }
  }

  /** 分享处理后的文本 */
  fun shareText(platformActions: LimiPlatformActions) {
    val text = processedText
    if (text.isNullOrBlank()) return
    platformActions.shareText(text)
  }

  private fun processText(text: String?) {
    processJob?.cancel()
    processJob = null
    val generation = ++processGeneration
    val inputText = text

    if (inputText.isNullOrBlank()) {
      isProcessing = false
      processedText = ""
      processedUrlList = emptyList()
      isEmpty = true
      isError = false
      isNotHasUrls = false
      return
    }

    processedText = ""
    processedUrlList = emptyList()
    isProcessing = true
    isEmpty = false
    isError = false
    isNotHasUrls = false

    val exceptionHandler = CoroutineExceptionHandler { _, e ->
      viewModelScope.launch(Dispatchers.Main) {
        if (generation != processGeneration) return@launch
        isProcessing = false
        isError = true
        processedText = getString(Res.string.processing_error, e.message ?: "")
      }
    }

    processJob =
      viewModelScope.launch(exceptionHandler) {
        try {
          val urls = extractUrlList(inputText)
          if (generation != processGeneration) return@launch
          if (urls.isEmpty()) {
            processedText = getString(Res.string.no_links_found)
            isNotHasUrls = true
          } else {
            val semaphore = Semaphore(5)

            val tasks = urls.map { url ->
              async(ioDispatcher) {
                semaphore.withPermit {
                  val processedResult = processUrl(url)
                  url to processedResult
                }
              }
            }

            val processedUrls = awaitAll(*tasks.toTypedArray()).toMap()
            if (generation != processGeneration) return@launch

            val resultText = replaceExtractedUrls(inputText, processedUrls)
            processedText = resultText
            processedUrlList = processedUrls.values.toList()
            val isIncognitoModeEnabled =
              DataStorePreferences.getBoolean(SettingIds.INCOGNITO_MODE, false)
            if (generation != processGeneration) return@launch
            if (!isIncognitoModeEnabled && resultText.isNotBlank()) {
              saveToHistory(inputText, resultText)
            }
          }
        } catch (e: CancellationException) {
          // 协程被取消时（例如用户退出屏幕或发起新编辑），直接传播取消，不写入错误状态。
          throw e
        } catch (e: Exception) {
          if (generation == processGeneration) {
            processedText = getString(Res.string.processing_error, e.message ?: "")
            isError = true
          }
        } finally {
          if (generation == processGeneration) {
            isProcessing = false
          }
        }
      }
  }

  private fun saveToHistory(originUrl: String, processedUrl: String) {
    viewModelScope.launch(ioDispatcher) {
      dao.insert(
        LimiHistoryEntity(
          originUrl = originUrl,
          processedUrl = processedUrl,
        ),
      )
    }
  }
}
