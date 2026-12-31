package personal.limi.tear

import dev.tear.host.Choice
import dev.tear.host.HostCtx
import dev.tear.host.Sent
import dev.tear.host.TearHostApp
import dev.tear.host.TearTest
import dev.tear.host.TestFailure
import dev.tear.host.World
import dev.tear.host.assertCond
import dev.tear.host.expect
import dev.tear.host.g
import dev.tear.host.json.JsonArray
import dev.tear.host.json.JsonObject
import dev.tear.host.json.JsonValue
import dev.tear.host.json.asBool
import dev.tear.host.json.asInt
import dev.tear.host.json.asObject
import dev.tear.host.json.asString
import dev.tear.host.json.jsonArr
import dev.tear.host.json.jsonBool
import dev.tear.host.json.jsonInt
import dev.tear.host.json.jsonObj
import dev.tear.host.json.jsonStr
import dev.tear.host.wire.TestInfo
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import personal.limi.data.rules.RuleConfig
import personal.limi.ir.LimiIrEngine
import personal.limi.ir.activeMaskFromConfig
import personal.limi.ir.compileBraveCleanUrlsViaRust
import personal.limi.ir.compileBraveDebounceViaRust
import personal.limi.ir.compileBraveQueryFilterViaRust
import personal.limi.ir.compileClearUrlsViaRust
import personal.limi.ir.compileFirefoxModuleViaRust
import personal.limi.ir.model.IrSource
import personal.limi.ir.model.RuleOverrides
import personal.limi.ir.runtime.LimiIrRuntime
import personal.limi.logic.ensureUrlScheme
import personal.limi.logic.hasUrlScheme
import personal.limi.logic.rules.cloud.brave.BraveQueryRule
import personal.limi.logic.rules.cloud.brave.DebounceRule
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsCatalog
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsProvider
import personal.limi.utils.extractUrlList
import personal.limi.utils.replaceExtractedUrls

const val LIMI_TEAR_TEST_ID: String = "limi-rule-pipeline"
const val LIMI_PLANTED_BUG: String = "incognito-leak"

private val FIREFOX_STRIP_LIST = setOf("gclid", "fbclid", "mkt_tok")
private val FIREFOX_ALLOW_LIST = setOf("googleadservices.com")

private const val UNTRACKER_BILIBILI_GROUP_ID = "7edf803f-c165-46ef-b4d1-b8cbc6b5cb65"

private val BRAVE_CLEAN_URLS_RULES =
  listOf(
    BraveQueryRule(
      include = listOf("*://*.amazon.com/*"),
      params = listOf("ref", "tag"),
    ),
  )

private val BRAVE_DEBOUNCE_RULES =
  listOf(
    DebounceRule(
      include = listOf("*://go.skimresources.com/*"),
      action = "redirect",
      param = "url",
    ),
  )

private val BRAVE_QUERY_FILTER_RULES =
  listOf(
    BraveQueryRule(
      include = listOf("*://*/*"),
      params = listOf("fbclid"),
    ),
  )

private val CLEAR_URLS_CATALOG =
  ClearUrlsCatalog(
    providers =
      mapOf(
        "globalRules" to
          ClearUrlsProvider(
            urlPattern = ".*",
            rules = listOf("yclid", "utm_source"),
            rawRules = listOf("/ref=[^/|?]*"),
          ),
      ),
  )

private val UNTRACKER_KOTLIN_SNIPPET =
  """
  Rule(
      id = "$UNTRACKER_BILIBILI_GROUP_ID",
      name = "Bilibili",
      description = "Remove tracking for Bilibili",
      script = ${"\"\"\""}
          if (${'$'}.matches(url, '.+\\.bilibili\\.com')) {
              url = ${'$'}.retainQueryParameters(url, 'business_id|business_type|itemsId|lottery_id|p|start_progress|t');
              return ${'$'}.removeQueryParameters(url, 'p', '1');
          }
      ${"\"\"\""}
  )
  """
    .trimIndent()

private val PIPELINE_IR_RUNTIME: LimiIrRuntime by lazy {
  val bundle =
    LimiIrEngine.linkModules(
      listOf(
        LimiIrEngine.compileSource(IrSource.UTM),
        LimiIrEngine.compileSource(IrSource.UTM_ENHANCED),
        compileFirefoxModuleViaRust(FIREFOX_STRIP_LIST, FIREFOX_ALLOW_LIST),
        compileBraveCleanUrlsViaRust(BRAVE_CLEAN_URLS_RULES),
        compileBraveDebounceViaRust(BRAVE_DEBOUNCE_RULES),
        compileBraveQueryFilterViaRust(BRAVE_QUERY_FILTER_RULES),
        compileClearUrlsViaRust(CLEAR_URLS_CATALOG),
        LimiIrEngine.compileSource(IrSource.UNTRACKER, UNTRACKER_KOTLIN_SNIPPET),
      ),
    )
  LimiIrRuntime(bundle)
}

/** Pure deterministic snapshot of [RuleConfig], granular [RuleOverrides], incognito & history. */
data class PipelineOracleState(
  var utmParams: Boolean = true,
  var utmParamsEnhanced: Boolean = false,
  var firefoxQueryStripping: Boolean = false,
  var braveCleanUrls: Boolean = false,
  var braveDebounce: Boolean = false,
  var braveQueryFilter: Boolean = false,
  var clearUrls: Boolean = false,
  var untracker: Boolean = true,
  var clearUrlsGlobalEnabled: Boolean = true,
  var untrackerBilibiliEnabled: Boolean = true,
  var incognitoMode: Boolean = false,
  var expectedHistoryCount: Int = 0,
) {
  fun toRuleConfig(): RuleConfig =
    RuleConfig(
      UTMParams = utmParams,
      UTMParamsEnhanced = utmParamsEnhanced,
      firefoxQueryStripping = firefoxQueryStripping,
      braveCleanUrls = braveCleanUrls,
      braveDebounce = braveDebounce,
      braveQueryFilter = braveQueryFilter,
      clearUrls = clearUrls,
      untracker = untracker,
    )

  fun toOverrides(): RuleOverrides =
    RuleOverrides()
      .withGroupEnabled(
        sourceId = IrSource.CLEAR_URLS.id,
        groupKey = "globalRules",
        defaultEnabled = true,
        enabled = clearUrlsGlobalEnabled,
      )
      .withGroupEnabled(
        sourceId = IrSource.UNTRACKER.id,
        groupKey = UNTRACKER_BILIBILI_GROUP_ID,
        defaultEnabled = true,
        enabled = untrackerBilibiliEnabled,
      )

  fun applyToggle(rule: String, enabled: Boolean) {
    when (rule) {
      "utm" -> utmParams = enabled
      "utmEnhanced" -> utmParamsEnhanced = enabled
      "firefox" -> firefoxQueryStripping = enabled
      "braveCleanUrls" -> braveCleanUrls = enabled
      "braveDebounce" -> braveDebounce = enabled
      "braveQueryFilter" -> braveQueryFilter = enabled
      "clearUrls" -> clearUrls = enabled
      "untracker" -> untracker = enabled
      "group:clearUrlsGlobal" -> clearUrlsGlobalEnabled = enabled
      "group:untrackerBilibili" -> untrackerBilibiliEnabled = enabled
      "incognito" -> incognitoMode = enabled
    }
  }
}

/**
 * Local Tear host wrapping Limi's real URL extraction and Limi IR multi-source cleaning pipeline
 * (without network or Android storage dependencies so every trial is 100% deterministic and fast).
 */
class LimiPipelineHostApp(private val plantedBug: String?) : TearHostApp {
  private var config =
    RuleConfig(
      UTMParams = true,
      UTMParamsEnhanced = false,
      firefoxQueryStripping = false,
      braveCleanUrls = false,
      braveDebounce = false,
      braveQueryFilter = false,
      clearUrls = false,
      untracker = true,
    )
  private var overrides = RuleOverrides()
  private var incognitoMode = false
  private val history = mutableListOf<Pair<String, String>>()

  fun historyCount(): Int = history.size

  fun currentConfig(): RuleConfig = config

  fun isIncognito(): Boolean = incognitoMode

  fun cleanUrlDeterministic(urlString: String): String {
    val activeMask = LimiIrEngine.activeMaskFromConfig(config)
    return PIPELINE_IR_RUNTIME.cleanUrlSync(
        urlString = urlString,
        activeMask = activeMask,
        overrides = overrides,
      )
      .cleanedUrl
  }

  override fun act(action: JsonValue): JsonValue {
    val obj = action.asObject ?: throw IllegalArgumentException("action must be an object")
    val kind = obj["kind"]?.asString ?: throw IllegalArgumentException("missing action kind")

    return when (kind) {
      "toggle" -> {
        val rule = obj["rule"]?.asString ?: throw IllegalArgumentException("missing rule")
        val enabled = obj["enabled"]?.asBool ?: throw IllegalArgumentException("missing enabled")
        applyToggle(rule, enabled)
        jsonObj(
          "kind" to jsonStr("toggle"),
          "rule" to jsonStr(rule),
          "enabled" to jsonBool(enabled),
        )
      }

      "cleanUrl" -> {
        val inputUrl = buildGeneratedUrl(obj)
        val cleanedOnce = cleanUrlDeterministic(inputUrl)
        val cleanedTwice = cleanUrlDeterministic(cleanedOnce)
        recordHistory(inputUrl, cleanedOnce)
        jsonObj(
          "kind" to jsonStr("cleanUrl"),
          "origin" to jsonStr(inputUrl),
          "expectedHost" to jsonStr(obj["host"]?.asString ?: "example.com"),
          "cleaned" to jsonStr(cleanedOnce),
          "cleanedTwice" to jsonStr(cleanedTwice),
          "historyCount" to jsonInt(history.size),
        )
      }

      "extractAndCleanText" -> {
        val inputUrl = buildGeneratedUrl(obj)
        val duplicate = obj["duplicate"]?.asBool ?: false
        val trailingPunctuation = obj["trailingPunctuation"]?.asString ?: "。"
        val text =
          if (duplicate) "查看链接 ($inputUrl) 以及重复链接 $inputUrl$trailingPunctuation"
          else "分享内容：$inputUrl$trailingPunctuation"
        val extracted = extractUrlList(text)
        val replacements = extracted.associateWith { cleanUrlDeterministic(it) }
        val resultText = replaceExtractedUrls(text, replacements)
        val cleanedUrls = replacements.values.toList()
        if (extracted.isNotEmpty()) {
          recordHistory(text, resultText)
        }
        jsonObj(
          "kind" to jsonStr("extractAndCleanText"),
          "origin" to jsonStr(inputUrl),
          "extractedCount" to jsonInt(extracted.size),
          "extracted" to jsonArr(extracted.map { jsonStr(it) }),
          "cleanedUrls" to jsonArr(cleanedUrls.map { jsonStr(it) }),
          "resultText" to jsonStr(resultText),
          "historyCount" to jsonInt(history.size),
        )
      }

      else -> throw IllegalArgumentException("unknown action kind: $kind")
    }
  }

  override fun observe(): JsonValue =
    jsonObj(
      "utm" to jsonBool(config.UTMParams),
      "utmEnhanced" to jsonBool(config.UTMParamsEnhanced),
      "firefox" to jsonBool(config.firefoxQueryStripping),
      "braveCleanUrls" to jsonBool(config.braveCleanUrls),
      "braveDebounce" to jsonBool(config.braveDebounce),
      "braveQueryFilter" to jsonBool(config.braveQueryFilter),
      "clearUrls" to jsonBool(config.clearUrls),
      "untracker" to jsonBool(config.untracker),
      "incognito" to jsonBool(incognitoMode),
      "historyCount" to jsonInt(history.size),
    )

  private fun applyToggle(rule: String, enabled: Boolean) {
    when (rule) {
      "utm" -> config = config.copy(UTMParams = enabled)
      "utmEnhanced" -> config = config.copy(UTMParamsEnhanced = enabled)
      "firefox" -> config = config.copy(firefoxQueryStripping = enabled)
      "braveCleanUrls" -> config = config.copy(braveCleanUrls = enabled)
      "braveDebounce" -> config = config.copy(braveDebounce = enabled)
      "braveQueryFilter" -> config = config.copy(braveQueryFilter = enabled)
      "clearUrls" -> config = config.copy(clearUrls = enabled)
      "untracker" -> config = config.copy(untracker = enabled)
      "group:clearUrlsGlobal" ->
        overrides =
          overrides.withGroupEnabled(
            sourceId = IrSource.CLEAR_URLS.id,
            groupKey = "globalRules",
            defaultEnabled = true,
            enabled = enabled,
          )
      "group:untrackerBilibili" ->
        overrides =
          overrides.withGroupEnabled(
            sourceId = IrSource.UNTRACKER.id,
            groupKey = UNTRACKER_BILIBILI_GROUP_ID,
            defaultEnabled = true,
            enabled = enabled,
          )
      "incognito" -> incognitoMode = enabled
      else -> throw IllegalArgumentException("unknown rule: $rule")
    }
  }

  private fun recordHistory(origin: String, processed: String) {
    val shouldRecord =
      if (plantedBug == LIMI_PLANTED_BUG) {
        true
      } else {
        !incognitoMode
      }
    if (shouldRecord && origin.isNotBlank() && processed.isNotBlank()) {
      history += origin to processed
    }
  }

  private fun buildGeneratedUrl(obj: JsonObject): String {
    val scheme = obj["scheme"]?.asString ?: "https://"
    val host = obj["host"]?.asString ?: "example.com"
    val path = obj["path"]?.asString ?: "/page"
    val wrapDebounce = obj["wrapDebounce"]?.asBool ?: false
    val debounceStyle = obj["debounceStyle"]?.asString ?: "absolute"
    val includeSafe = obj["includeSafe"]?.asBool ?: true
    val includeTracking = obj["includeTracking"]?.asBool ?: true
    val uppercaseTracking = obj["uppercaseTracking"]?.asBool ?: false

    val queryParts = mutableListOf<String>()
    if (includeTracking) {
      queryParts += if (uppercaseTracking) "UTM_SOURCE=share" else "utm_source=share"
      queryParts += if (uppercaseTracking) "Utm_Custom=trace" else "utm_custom=trace"
      queryParts += if (uppercaseTracking) "GcLid=g123" else "gclid=g123"
      queryParts += if (uppercaseTracking) "FBCLID=fb456" else "fbclid=fb456"
      queryParts += if (uppercaseTracking) "YCLID=y789" else "yclid=y789"
      queryParts += if (uppercaseTracking) "REF=home" else "ref=home"
      queryParts += "spm_id_from=333.1007"
      queryParts += "p=1"
    }
    if (includeSafe) {
      if (host == "www.bilibili.com") {
        queryParts += "t=30"
      } else {
        queryParts += "keep=1"
      }
    }

    val querySuffix = if (queryParts.isEmpty()) "" else "?${queryParts.joinToString("&")}"
    val innerUrl = "$scheme$host$path$querySuffix"
    return if (wrapDebounce) {
      val rawTarget =
        when (debounceStyle) {
          "schemeRelative" -> "//$host$path$querySuffix"
          "nestedSchemeInQuery" -> {
            val extra = "next=https://other.example"
            val q = if (queryParts.isEmpty()) "?$extra" else "$querySuffix&$extra"
            "$host$path$q"
          }
          else -> ensureUrlScheme(innerUrl)
        }
      val targetForParam = rawTarget.encodeURLParameter()
      val debouncePath = if (path.isEmpty()) "" else "/"
      "${scheme}go.skimresources.com$debouncePath?url=$targetForParam"
    } else {
      innerUrl
    }
  }
}

private val RULE_NAMES =
  listOf(
    "utm",
    "utmEnhanced",
    "firefox",
    "braveCleanUrls",
    "braveDebounce",
    "braveQueryFilter",
    "clearUrls",
    "untracker",
    "group:clearUrlsGlobal",
    "group:untrackerBilibili",
    "incognito",
  )

private fun toggleGen() =
  g.objectOf(
    "kind" to g.constant("toggle"),
    "rule" to g.element(RULE_NAMES.map { jsonStr(it) }),
    "enabled" to g.bool(),
  )

private fun cleanUrlGen() =
  g.objectOf(
    "kind" to g.constant("cleanUrl"),
    "scheme" to g.element(jsonStr("https://"), jsonStr("http://"), jsonStr("")),
    "host" to
      g.element(
        jsonStr("example.com"),
        jsonStr("www.bilibili.com"),
        jsonStr("www.amazon.com"),
        jsonStr("googleadservices.com"),
      ),
    "path" to
      g.element(
        jsonStr(""),
        jsonStr("/video/BV1xx411c7mD"),
        jsonStr("/dp/B001"),
        jsonStr("/article"),
      ),
    "wrapDebounce" to g.bool(),
    "debounceStyle" to
      g.element(jsonStr("absolute"), jsonStr("schemeRelative"), jsonStr("nestedSchemeInQuery")),
    "includeSafe" to g.bool(),
    "includeTracking" to g.bool(),
    "uppercaseTracking" to g.bool(),
  )

private fun extractTextGen() =
  g.objectOf(
    "kind" to g.constant("extractAndCleanText"),
    "scheme" to g.element(jsonStr("https://"), jsonStr("")),
    "host" to
      g.element(jsonStr("example.com"), jsonStr("www.bilibili.com"), jsonStr("www.amazon.com")),
    "path" to g.element(jsonStr(""), jsonStr("/video/BV1xx411c7mD"), jsonStr("/article")),
    "wrapDebounce" to g.constant(false),
    "includeSafe" to g.bool(),
    "includeTracking" to g.bool(),
    "duplicate" to g.bool(),
    "trailingPunctuation" to
      g.frequency(
        5 to g.constant("。"),
        4 to g.constant(""),
        1 to g.constant("."),
      ),
  )

/**
 * Anomaly Tear model test for Limi's URL extraction, Limi IR multi-source cleaning pipeline,
 * granular rule-group overrides, and incognito history invariants.
 */
class LimiRulePipelineTearTest : TearTest<PipelineOracleState> {
  override fun info(): TestInfo =
    TestInfo(
      id = LIMI_TEAR_TEST_ID,
      description =
        "Limi URL extraction, Limi IR multi-source cleaning pipeline, granular group overrides, and incognito invariants",
      maxSteps = 12,
      bug = LIMI_PLANTED_BUG,
      hosts = listOf("pipeline"),
    )

  override fun hosts(): Map<String, (HostCtx) -> TearHostApp> =
    mapOf("pipeline" to { ctx -> LimiPipelineHostApp(ctx.bug) })

  override fun state(): PipelineOracleState = PipelineOracleState()

  override fun encodeState(state: PipelineOracleState): JsonValue =
    jsonObj(
      "utm" to jsonBool(state.utmParams),
      "utmEnhanced" to jsonBool(state.utmParamsEnhanced),
      "firefox" to jsonBool(state.firefoxQueryStripping),
      "braveCleanUrls" to jsonBool(state.braveCleanUrls),
      "braveDebounce" to jsonBool(state.braveDebounce),
      "braveQueryFilter" to jsonBool(state.braveQueryFilter),
      "clearUrls" to jsonBool(state.clearUrls),
      "untracker" to jsonBool(state.untracker),
      "clearUrlsGlobalEnabled" to jsonBool(state.clearUrlsGlobalEnabled),
      "untrackerBilibiliEnabled" to jsonBool(state.untrackerBilibiliEnabled),
      "incognito" to jsonBool(state.incognitoMode),
      "expectedHistoryCount" to jsonInt(state.expectedHistoryCount),
    )

  override fun choices(w: World<PipelineOracleState>): List<Choice> =
    listOf(
      Choice.generated("toggle", toggleGen(), weight = 2),
      Choice.generated("cleanUrl", cleanUrlGen(), weight = 3),
      Choice.generated("extractAndCleanText", extractTextGen(), weight = 2),
    )

  override fun act(w: World<PipelineOracleState>, action: JsonValue) {
    w.send("pipeline", action)
  }

  override fun reply(w: World<PipelineOracleState>, sent: Sent, reply: JsonValue) {
    val replyObj = reply.asObject ?: throw TestFailure.assertion("reply-object", "reply not object")
    val kind = replyObj["kind"]?.asString ?: ""
    val actionObj = sent.action.asObject ?: JsonObject.EMPTY

    when (kind) {
      "toggle" -> {
        val rule = replyObj["rule"]?.asString ?: ""
        val enabled = replyObj["enabled"]?.asBool ?: false
        w.state.applyToggle(rule, enabled)
      }

      "cleanUrl" -> {
        val origin = replyObj["origin"]?.asString ?: ""
        val cleaned = replyObj["cleaned"]?.asString ?: ""
        val cleanedTwice = replyObj["cleanedTwice"]?.asString ?: ""
        val beforeCount = w.state.expectedHistoryCount
        val afterCount = replyObj["historyCount"]?.asInt ?: -1

        if (w.state.incognitoMode) {
          assertCond(
            afterCount == beforeCount,
            "incognito-no-history",
            "incognito mode leaked history: before=$beforeCount after=$afterCount",
          )
        } else {
          w.state.expectedHistoryCount += 1
        }

        verifyCleanUrlInvariants(
          origin = origin,
          cleaned = cleaned,
          cleanedTwice = cleanedTwice,
          actionObj = actionObj,
          state = w.state,
        )
      }

      "extractAndCleanText" -> {
        val origin = replyObj["origin"]?.asString ?: ""
        val extracted =
          (replyObj["extracted"] as? JsonArray)?.items?.mapNotNull { it.asString } ?: emptyList()
        val cleanedUrls =
          (replyObj["cleanedUrls"] as? JsonArray)?.items?.mapNotNull { it.asString } ?: emptyList()
        val beforeCount = w.state.expectedHistoryCount
        val afterCount = replyObj["historyCount"]?.asInt ?: -1

        assertCond(
          extracted.size == extracted.distinct().size,
          "extracted-links-distinct",
          "duplicate extracted URLs: $extracted",
        )
        assertCond(
          extracted.size == 1,
          "extracted-single-link",
          "expected 1 distinct URL, got $extracted",
        )
        expect(extracted.first(), "extracted-matches-origin").toEqual(jsonStr(origin))
        expect(cleanedUrls.size, "cleaned-url-count").toEqual(jsonInt(extracted.size))
        val resultText = replyObj["resultText"]?.asString ?: ""
        assertCond(
          cleanedUrls.all { it in resultText },
          "replaced-text-contains-cleaned-url",
          "cleaned URLs $cleanedUrls missing from resultText='$resultText'",
        )

        if (w.state.incognitoMode) {
          assertCond(
            afterCount == beforeCount,
            "incognito-no-history",
            "incognito mode leaked text history: before=$beforeCount after=$afterCount",
          )
        } else if (extracted.isNotEmpty()) {
          w.state.expectedHistoryCount += 1
        }
      }
    }
  }

  override fun check(w: World<PipelineOracleState>) {
    val app = w.app<LimiPipelineHostApp>("pipeline")
    expect(app.historyCount(), "history-count-agrees")
      .toEqual(jsonInt(w.state.expectedHistoryCount))
    expect(app.isIncognito(), "incognito-flag-agrees").toEqual(jsonBool(w.state.incognitoMode))
    expect(app.currentConfig() == w.state.toRuleConfig(), "rule-config-agrees")
      .toEqual(jsonBool(true))

    if (w.state.incognitoMode) w.collect("incognito-active")
    if (w.state.braveDebounce) w.collect("debounce-enabled")
    if (w.state.clearUrls) w.collect("clearurls-enabled")
    if (w.state.untracker) w.collect("untracker-enabled")
    if (!w.state.untrackerBilibiliEnabled) w.collect("bilibili-group-disabled")
    if (app.historyCount() > 0) w.collect("history-recorded")
  }

  private fun verifyCleanUrlInvariants(
    origin: String,
    cleaned: String,
    cleanedTwice: String,
    actionObj: JsonObject,
    state: PipelineOracleState,
  ) {
    val config = state.toRuleConfig()

    // 1. Idempotence
    expect(cleanedTwice, "idempotent").toEqual(jsonStr(cleaned))

    // 2. Scheme-style preservation
    val hadScheme = hasUrlScheme(origin)
    if (!hadScheme) {
      assertCond(
        !hasUrlScheme(cleaned),
        "schemeless-style-preserved",
        "scheme-less URL '$origin' gained scheme in '$cleaned'",
      )
    } else {
      assertCond(
        hasUrlScheme(cleaned),
        "scheme-preserved",
        "URL with scheme '$origin' lost scheme in '$cleaned'",
      )
    }

    val parsed = Url(ensureUrlScheme(cleaned))
    val host = parsed.host.lowercase()
    val paramNames = parsed.parameters.names().map { it.lowercase() }.toSet()

    // 3. Debounce unwrapping check
    val wrappedInDebounce = actionObj["wrapDebounce"]?.asBool == true
    val expectedHost = (actionObj["host"]?.asString ?: "example.com").lowercase()
    if (wrappedInDebounce && config.braveDebounce) {
      assertCond(
        host != "go.skimresources.com",
        "debounce-unwrapped",
        "expected debounce to unwrap '$origin', still got '$cleaned'",
      )
      assertCond(
        host == expectedHost,
        "debounce-target-host-preserved",
        "expected debounced host '$expectedHost' from '$origin', got host='$host' in '$cleaned'",
      )
    }

    if (host == "go.skimresources.com") return

    // 4. Active tracking-parameter stripping invariants
    if (config.UTMParams) {
      assertCond("utm_source" !in paramNames, "utm-stripped", "utm_source survived in '$cleaned'")
    }
    if (config.UTMParamsEnhanced) {
      assertCond(
        paramNames.none { it.startsWith("utm_") },
        "utm-enhanced-stripped",
        "utm_* param survived in '$cleaned'",
      )
    }
    if (config.firefoxQueryStripping && host !in FIREFOX_ALLOW_LIST) {
      assertCond(
        "gclid" !in paramNames && "fbclid" !in paramNames,
        "firefox-stripped",
        "firefox stripList param survived in '$cleaned'",
      )
    }
    if (config.braveCleanUrls && host == "www.amazon.com") {
      assertCond(
        "ref" !in paramNames,
        "brave-clean-urls-stripped",
        "amazon ref survived in '$cleaned'",
      )
    }
    if (config.braveQueryFilter) {
      assertCond(
        "fbclid" !in paramNames,
        "brave-query-filter-stripped",
        "fbclid survived in '$cleaned'",
      )
    }
    if (config.clearUrls && state.clearUrlsGlobalEnabled) {
      assertCond("yclid" !in paramNames, "clearurls-stripped", "yclid survived in '$cleaned'")
    }
    if (config.untracker && state.untrackerBilibiliEnabled && host == "www.bilibili.com") {
      assertCond(
        "spm_id_from" !in paramNames && parsed.parameters["p"] != "1",
        "untracker-bilibili-stripped",
        "bilibili tracking param survived in '$cleaned'",
      )
    }

    // 5. Safe parameter preservation
    val includeSafe = actionObj["includeSafe"]?.asBool == true
    if (includeSafe) {
      if (host == "www.bilibili.com") {
        assertCond(
          parsed.parameters["t"] == "30",
          "bilibili-safe-param-preserved",
          "expected t=30 to survive in '$cleaned'",
        )
      } else {
        assertCond(
          parsed.parameters["keep"] == "1",
          "safe-param-preserved",
          "expected keep=1 to survive in '$cleaned'",
        )
      }
    }
  }
}
