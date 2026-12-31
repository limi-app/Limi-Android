package personal.limi.logic.rules.cloud

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import personal.limi.ir.LimiIrEngine
import personal.limi.ir.model.IrSource
import personal.limi.logic.rules.cloud.brave.BraveQueryRule
import personal.limi.logic.rules.cloud.brave.CleanUrlsRuleKeys
import personal.limi.logic.rules.cloud.brave.DebounceRuleKeys
import personal.limi.logic.rules.cloud.brave.QueryFilterRuleKeys
import personal.limi.logic.rules.cloud.brave.parseCleanUrls
import personal.limi.logic.rules.cloud.brave.parseDebounce
import personal.limi.logic.rules.cloud.brave.parseQueryFilter
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsRuleKeys
import personal.limi.logic.rules.cloud.clearurlsxyz.parseClearUrls
import personal.limi.logic.rules.cloud.firefox.FirefoxRuleKeys
import personal.limi.logic.rules.cloud.firefox.parseQueryStrippingRecords
import personal.limi.logic.rules.cloud.untracker.UntrackerRuleKeys
import personal.limi.ui.screen.SettingIds
import personal.limi.utils.datastore.DataStorePreferences

object CloudRuleRepository {

  private const val FIREFOX_QUERY_STRIPPING_URL =
    "https://firefox.settings.services.mozilla.com/v1/buckets/main/collections/query-stripping/records"

  private const val BRAVE_CLEAN_URLS_URL =
    "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/clean-urls.json"

  private const val BRAVE_DEBOUNCE_URL =
    "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/debounce.json"

  private const val BRAVE_QUERY_FILTER_URL =
    "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/query-filter.json"

  private const val CLEAR_URLS_DATA_URL = "https://rules1.clearurls.xyz/data.minify.json"

  private const val CLEAR_URLS_HASH_URL = "https://rules1.clearurls.xyz/rules.minify.hash"

  private const val UNTRACKER_RULES_URL =
    "https://raw.githubusercontent.com/zhanghai/Untracker/master/app/src/main/java/me/zhanghai/android/untracker/BuiltinRuleList.kt"

  private val GITHUB_AUTH_HOSTS = setOf("raw.githubusercontent.com", "api.github.com", "github.com")

  private const val CONNECT_TIMEOUT_MS = 10_000L
  private const val SOCKET_TIMEOUT_MS = 15_000L
  private const val REQUEST_TIMEOUT_MS = 20_000L

  private val client =
    HttpClient(CIO) {
      expectSuccess = true
      install(HttpTimeout) {
        requestTimeoutMillis = REQUEST_TIMEOUT_MS
        connectTimeoutMillis = CONNECT_TIMEOUT_MS
        socketTimeoutMillis = SOCKET_TIMEOUT_MS
      }
    }

  /**
   * Returns whether a request URL is an HTTPS GitHub endpoint eligible to receive the user's
   * personal access token. Never leaks credentials to non-GitHub hosts or plaintext HTTP.
   */
  internal fun shouldAttachGitHubAuth(url: Url): Boolean =
    url.protocol.name.equals("https", ignoreCase = true) &&
      url.host.lowercase() in GITHUB_AUTH_HOSTS

  internal fun buildGitHubAuthHeader(url: Url, rawToken: String): String? {
    if (!shouldAttachGitHubAuth(url)) return null
    val trimmed = rawToken.trim()
    if (trimmed.isEmpty() || trimmed.any { it == '\r' || it == '\n' }) return null
    return "Bearer $trimmed"
  }

  private suspend fun fetchText(urlString: String): String {
    val parsedUrl = Url(urlString)
    val authHeader =
      if (shouldAttachGitHubAuth(parsedUrl)) {
        buildGitHubAuthHeader(
          url = parsedUrl,
          rawToken = DataStorePreferences.getString(SettingIds.GITHUB_TOKEN, ""),
        )
      } else {
        null
      }

    return client
      .get(urlString) {
        if (authHeader != null) {
          header(HttpHeaders.Authorization, authHeader)
        }
      }
      .bodyAsText()
  }

  suspend fun syncFirefoxQueryStripping() {
    val body = fetchText(FIREFOX_QUERY_STRIPPING_URL)
    val data = parseQueryStrippingRecords(body)
    DataStorePreferences.putStringSet(FirefoxRuleKeys.QUERY_STRIPPING_STRIP_LIST, data.stripList)
    DataStorePreferences.putStringSet(FirefoxRuleKeys.QUERY_STRIPPING_ALLOW_LIST, data.allowList)
    DataStorePreferences.putLong(FirefoxRuleKeys.QUERY_STRIPPING_LAST_MODIFIED, data.lastModified)
  }

  suspend fun syncCleanUrls() =
    syncQueryRules(
      url = BRAVE_CLEAN_URLS_URL,
      rulesKey = CleanUrlsRuleKeys.RULES,
      versionKey = CleanUrlsRuleKeys.VERSION_HASH,
      parser = ::parseCleanUrls,
    )

  suspend fun syncQueryFilter() =
    syncQueryRules(
      url = BRAVE_QUERY_FILTER_URL,
      rulesKey = QueryFilterRuleKeys.RULES,
      versionKey = QueryFilterRuleKeys.VERSION_HASH,
      parser = ::parseQueryFilter,
    )

  suspend fun syncDebounce() {
    val body = fetchText(BRAVE_DEBOUNCE_URL)
    val rules = parseDebounce(body)
    DataStorePreferences.putString(DebounceRuleKeys.RULES, cloudRulesJson.encodeToString(rules))
    DataStorePreferences.putString(DebounceRuleKeys.VERSION_HASH, contentHash(body))
  }

  suspend fun syncClearUrls() {
    val data = fetchText(CLEAR_URLS_DATA_URL)
    val remoteHash = fetchText(CLEAR_URLS_HASH_URL).trim().lowercase()
    check(remoteHash.isNotEmpty() && contentHash(data) == remoteHash) { "ClearURLs hash mismatch" }
    val catalog = parseClearUrls(data)
    DataStorePreferences.putString(ClearUrlsRuleKeys.RULES, cloudRulesJson.encodeToString(catalog))
    DataStorePreferences.putString(ClearUrlsRuleKeys.VERSION_HASH, remoteHash)
  }

  suspend fun syncUntracker() {
    val body = fetchText(UNTRACKER_RULES_URL)
    val module = LimiIrEngine.compileSource(IrSource.UNTRACKER, body)
    check(module.rules.isNotEmpty()) { "Untracker rules parse failed or empty" }
    DataStorePreferences.putString(UntrackerRuleKeys.RULES, body)
    DataStorePreferences.putString(UntrackerRuleKeys.VERSION_HASH, contentHash(body))
  }

  private suspend fun syncQueryRules(
    url: String,
    rulesKey: String,
    versionKey: String,
    parser: (String) -> List<BraveQueryRule>,
  ) {
    val body = fetchText(url)
    val rules = parser(body)
    DataStorePreferences.putString(rulesKey, cloudRulesJson.encodeToString(rules))
    DataStorePreferences.putString(versionKey, contentHash(body))
  }

  fun close() {
    client.close()
  }
}
