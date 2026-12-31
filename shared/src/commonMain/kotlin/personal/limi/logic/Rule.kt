package personal.limi.logic

import personal.limi.data.rules.RuleConfig
import personal.limi.ir.LimiIrEngine
import personal.limi.ir.activeMaskFromConfig
import personal.limi.ir.loadCurrentRuntime
import personal.limi.ir.loadRuleOverrides
import personal.limi.utils.KtorIrNetworkResolver
import personal.limi.utils.datastore.DataStorePreferences

object RuleIds {
  const val UTM_PARAMS = "utm_params_rules"
  const val UTM_PARAMS_ENHANCED = "utm_params_enhanced_rules"
  const val FIREFOX_QUERY_STRIPPING = "firefox_query_stripping_rules"
  const val BRAVE_CLEAN_URLS = "brave_clean_urls_rules"
  const val BRAVE_DEBOUNCE = "brave_debounce_rules"
  const val BRAVE_QUERY_FILTER = "brave_query_filter_rules"
  const val CLEAR_URLS = "clear_urls_rules"
  const val UNTRACKER = "untracker_rules"
  const val RULE_OVERRIDES = "ir_rule_overrides"
}

private val URL_SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*")
private val SCHEME_PREFIX_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:(//)?")

/** 判断链接是否自带协议头 */
internal fun hasUrlScheme(urlString: String): Boolean {
  val colonIndex = urlString.indexOf(':')
  if (colonIndex <= 0) return false
  val candidate = urlString.substring(0, colonIndex)
  if (!URL_SCHEME_REGEX.matches(candidate)) return false
  // 排除 host:port 误判（如 a.com:8080）：合法 scheme 不含 "."
  if (candidate.contains('.')) return false
  // localhost 是唯一常见的无 "." hostname
  if (candidate.lowercase() == "localhost") return false
  // host:port 误判（如 intranet:8080）：冒号后是纯数字端口时视为 host:port
  val port =
    urlString
      .substring(colonIndex + 1)
      .substringBefore('/')
      .substringBefore('?')
      .substringBefore('#')
  if (port.isNotEmpty() && port.all { it.isDigit() }) return false
  return true
}

/** 为不带协议的链接补全 http://，避免被解析为 http://localhost/<path> */
internal fun ensureUrlScheme(urlString: String): String =
  if (hasUrlScheme(urlString)) urlString else "http://$urlString"

/** 保持用户链接原样式：原链接不带协议头时，不输出协议头 */
internal fun applyOriginalSchemeStyle(result: String, hadScheme: Boolean): String =
  if (hadScheme || !hasUrlScheme(result)) result else result.replaceFirst(SCHEME_PREFIX_REGEX, "")

suspend fun processUrl(urlString: String): String {
  val ruleConfig =
    RuleConfig(
      UTMParams = DataStorePreferences.getBoolean(RuleIds.UTM_PARAMS, true),
      UTMParamsEnhanced = DataStorePreferences.getBoolean(RuleIds.UTM_PARAMS_ENHANCED, false),
      firefoxQueryStripping =
        DataStorePreferences.getBoolean(RuleIds.FIREFOX_QUERY_STRIPPING, false),
      braveCleanUrls = DataStorePreferences.getBoolean(RuleIds.BRAVE_CLEAN_URLS, false),
      braveDebounce = DataStorePreferences.getBoolean(RuleIds.BRAVE_DEBOUNCE, false),
      braveQueryFilter = DataStorePreferences.getBoolean(RuleIds.BRAVE_QUERY_FILTER, false),
      clearUrls = DataStorePreferences.getBoolean(RuleIds.CLEAR_URLS, false),
      untracker = DataStorePreferences.getBoolean(RuleIds.UNTRACKER, false),
    )

  val activeMask = LimiIrEngine.activeMaskFromConfig(ruleConfig)
  if (activeMask == 0) return urlString

  val runtime = LimiIrEngine.loadCurrentRuntime()
  val overrides = LimiIrEngine.loadRuleOverrides()
  return runtime
    .cleanUrl(
      urlString = urlString,
      activeMask = activeMask,
      overrides = overrides,
      networkResolver = KtorIrNetworkResolver,
    )
    .cleanedUrl
}
