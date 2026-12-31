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
import dev.tear.host.json.JsonObject
import dev.tear.host.json.JsonValue
import dev.tear.host.json.asBool
import dev.tear.host.json.asObject
import dev.tear.host.json.asString
import dev.tear.host.json.jsonBool
import dev.tear.host.json.jsonInt
import dev.tear.host.json.jsonObj
import dev.tear.host.json.jsonStr
import dev.tear.host.wire.TestInfo
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import kotlin.io.encoding.Base64
import personal.limi.data.rules.RuleConfig
import personal.limi.ir.LimiIrEngine
import personal.limi.ir.activeMaskFromConfig
import personal.limi.ir.compileBraveCleanUrlsViaRust
import personal.limi.ir.compileBraveDebounceViaRust
import personal.limi.ir.compileBraveQueryFilterViaRust
import personal.limi.ir.compileClearUrlsViaRust
import personal.limi.ir.compileFirefoxModuleViaRust
import personal.limi.ir.model.IrConflictPolicy
import personal.limi.ir.model.IrSource
import personal.limi.ir.runtime.LimiIrRuntime
import personal.limi.logic.applyOriginalSchemeStyle
import personal.limi.logic.ensureUrlScheme
import personal.limi.logic.hasUrlScheme
import personal.limi.logic.rules.cloud.brave.BraveQueryRule
import personal.limi.logic.rules.cloud.brave.DebounceRule
import personal.limi.logic.rules.cloud.brave.processCleanUrls
import personal.limi.logic.rules.cloud.brave.processDebounce
import personal.limi.logic.rules.cloud.brave.processQueryFilter
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsCatalog
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsProvider
import personal.limi.logic.rules.cloud.clearurlsxyz.processClearUrls
import personal.limi.logic.rules.cloud.firefox.processQueryStripping
import personal.limi.logic.rules.common.processUTMParams
import personal.limi.logic.rules.common.processUTMParamsEnhanced

const val LIMI_IR_DIFF_TEST_ID: String = "limi-ir-differential"
const val LIMI_IR_DIFF_PLANTED_BUG: String = "drop-exemption"

private val DIFF_FIREFOX_STRIP = setOf("gclid", "fbclid", "utm_source", "mkt_tok")
private val DIFF_FIREFOX_ALLOW = setOf("googleadservices.com")

private val DIFF_BRAVE_CLEAN =
  listOf(
    BraveQueryRule(
      include = listOf("*://*.amazon.*/*"),
      exclude = listOf("*://smile.amazon.com/*"),
      params = listOf("tag", "ref", "fbclid"),
    ),
    BraveQueryRule(
      include = listOf("*://*/*"),
      params = listOf("utm_source", "mc_eid"),
    ),
  )

private val DIFF_BRAVE_FILTER =
  listOf(
    BraveQueryRule(
      include = listOf("*://*/*"),
      params = listOf("fbclid", "yclid"),
    ),
  )

private val DIFF_BRAVE_DEBOUNCE =
  listOf(
    DebounceRule(
      include = listOf("*://go.skimresources.com/*"),
      action = "redirect",
      param = "url",
    ),
    DebounceRule(
      include = listOf("*://b64.example/*"),
      action = "base64,redirect",
      param = "u",
    ),
    DebounceRule(
      include = listOf("*://amp.example/*"),
      action = "regex-path",
      param = "^/c/s/(.+)$",
      prepend_scheme = "https",
    ),
    DebounceRule(
      include = listOf("*://tpl.example/*"),
      action = "regex-path-template",
      param = "^/r/([^/]+)/(.+)$",
      redirect_url_template = "https://$1/$2",
    ),
  )

private val DIFF_CLEAR_URLS =
  ClearUrlsCatalog(
    providers =
      mapOf(
        "globalRules" to
          ClearUrlsProvider(
            urlPattern = ".*",
            rules = listOf("yclid", "utm_source", "campaign_[0-9]+"),
            referralMarketing = listOf("aff_id"),
          ),
        "amazon" to
          ClearUrlsProvider(
            urlPattern = "^https?://(?:www\\.)?amazon\\.com",
            rules = listOf("pd_rd_w"),
            rawRules = listOf("/ref=[^/?#]*"),
            exceptions = listOf("^https?://www\\.amazon\\.com/gp/keep"),
          ),
      ),
  )

data class DifferentialOracleState(
  var utm: Boolean = true,
  var utmEnhanced: Boolean = false,
  var firefox: Boolean = true,
  var braveCleanUrls: Boolean = true,
  var braveDebounce: Boolean = true,
  var braveQueryFilter: Boolean = true,
  var clearUrls: Boolean = true,
  var checksExecuted: Int = 0,
) {
  fun toRuleConfig(): RuleConfig =
    RuleConfig(
      UTMParams = utm,
      UTMParamsEnhanced = utmEnhanced,
      firefoxQueryStripping = firefox,
      braveCleanUrls = braveCleanUrls,
      braveDebounce = braveDebounce,
      braveQueryFilter = braveQueryFilter,
      clearUrls = clearUrls,
      untracker = false,
    )

  fun applyToggle(rule: String, enabled: Boolean) {
    when (rule) {
      "utm" -> utm = enabled
      "utmEnhanced" -> utmEnhanced = enabled
      "firefox" -> firefox = enabled
      "braveCleanUrls" -> braveCleanUrls = enabled
      "braveDebounce" -> braveDebounce = enabled
      "braveQueryFilter" -> braveQueryFilter = enabled
      "clearUrls" -> clearUrls = enabled
    }
  }
}

/**
 * Differential host executing BOTH the legacy sequential multi-adapter pipeline AND Limi IR's
 * linked & host-indexed runtime on identical inputs so Tear searches for any semantic divergence.
 */
class LimiIrDifferentialHostApp(private val plantedBug: String?) : TearHostApp {
  private val runtime: LimiIrRuntime =
    buildRuntime(dropExemptions = plantedBug == LIMI_IR_DIFF_PLANTED_BUG)
  private var config = DifferentialOracleState().toRuleConfig()

  override fun act(action: JsonValue): JsonValue {
    val obj = action.asObject ?: throw IllegalArgumentException("action must be an object")
    val kind = obj["kind"]?.asString ?: throw IllegalArgumentException("missing action kind")

    return when (kind) {
      "toggle" -> {
        val rule = obj["rule"]?.asString ?: throw IllegalArgumentException("missing rule")
        val enabled = obj["enabled"]?.asBool ?: throw IllegalArgumentException("missing enabled")
        config =
          when (rule) {
            "utm" -> config.copy(UTMParams = enabled)
            "utmEnhanced" -> config.copy(UTMParamsEnhanced = enabled)
            "firefox" -> config.copy(firefoxQueryStripping = enabled)
            "braveCleanUrls" -> config.copy(braveCleanUrls = enabled)
            "braveDebounce" -> config.copy(braveDebounce = enabled)
            "braveQueryFilter" -> config.copy(braveQueryFilter = enabled)
            "clearUrls" -> config.copy(clearUrls = enabled)
            else -> throw IllegalArgumentException("unknown rule: $rule")
          }
        jsonObj(
          "kind" to jsonStr("toggle"),
          "rule" to jsonStr(rule),
          "enabled" to jsonBool(enabled),
        )
      }

      "compareUrl" -> {
        val inputUrl = buildDifferentialUrl(obj)
        val legacyOut = runLegacyPipeline(inputUrl, config)
        val activeMask = LimiIrEngine.activeMaskFromConfig(config)
        val irOut =
          runtime
            .cleanUrlSync(inputUrl, activeMask, conflictPolicy = IrConflictPolicy.PER_SOURCE_EXACT)
            .cleanedUrl
        val irTwice =
          runtime
            .cleanUrlSync(irOut, activeMask, conflictPolicy = IrConflictPolicy.PER_SOURCE_EXACT)
            .cleanedUrl

        jsonObj(
          "kind" to jsonStr("compareUrl"),
          "input" to jsonStr(inputUrl),
          "legacyOut" to jsonStr(legacyOut),
          "irOut" to jsonStr(irOut),
          "irTwice" to jsonStr(irTwice),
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
    )

  private fun runLegacyPipeline(urlString: String, cfg: RuleConfig): String {
    val hadScheme = hasUrlScheme(urlString)
    var current = Url(ensureUrlScheme(urlString))

    if (cfg.braveDebounce) {
      current = processDebounce(current, DIFF_BRAVE_DEBOUNCE) ?: current
    }
    if (cfg.UTMParams) current = processUTMParams(current)
    if (cfg.UTMParamsEnhanced) current = processUTMParamsEnhanced(current)
    if (cfg.firefoxQueryStripping) {
      current = processQueryStripping(current, DIFF_FIREFOX_STRIP, DIFF_FIREFOX_ALLOW)
    }
    if (cfg.braveCleanUrls) current = processCleanUrls(current, DIFF_BRAVE_CLEAN)
    if (cfg.braveQueryFilter) current = processQueryFilter(current, DIFF_BRAVE_FILTER)
    if (cfg.clearUrls) current = processClearUrls(current, DIFF_CLEAR_URLS)

    return applyOriginalSchemeStyle(current.toString(), hadScheme).ifEmpty { urlString }
  }

  private fun buildDifferentialUrl(obj: JsonObject): String {
    val scheme = obj["scheme"]?.asString ?: "https://"
    val host = obj["host"]?.asString ?: "example.com"
    val path = obj["path"]?.asString ?: "/item"
    val wrapper = obj["wrapper"]?.asString ?: "none"
    val includeFragment = obj["includeFragment"]?.asBool ?: false
    val uppercase = obj["uppercase"]?.asBool ?: false

    val k = { name: String -> if (uppercase) name.uppercase() else name }
    val query =
      listOf(
          "${k("utm_source")}=s",
          "${k("utm_custom")}=c",
          "${k("gclid")}=g1",
          "${k("fbclid")}=f1",
          "${k("yclid")}=y1",
          "${k("mc_eid")}=m1",
          "${k("tag")}=t1",
          "${k("pd_rd_w")}=p1",
          "${k("campaign_42")}=c42",
          "keep=1",
        )
        .joinToString("&")
    val fragment = if (includeFragment) "#yclid=9&keep_frag=1" else ""
    val inner = "$scheme$host$path?$query$fragment"
    val innerWithScheme = ensureUrlScheme(inner)

    return when (wrapper) {
      "redirect" -> "${scheme}go.skimresources.com/?url=${innerWithScheme.encodeURLParameter()}"
      "base64" -> {
        val b64 =
          Base64.encode(innerWithScheme.encodeToByteArray())
            .replace('+', '-')
            .replace('/', '_')
            .trimEnd('=')
        "${scheme}b64.example/go?u=$b64"
      }
      "regexPath" -> "${scheme}amp.example/c/s/$host$path?$query$fragment"
      "regexTemplate" -> "${scheme}tpl.example/r/$host${path.ifEmpty { "/home" }}?$query$fragment"
      else -> inner
    }
  }

  companion object {
    private fun buildRuntime(dropExemptions: Boolean): LimiIrRuntime {
      val firefox =
        compileFirefoxModuleViaRust(
          stripList = DIFF_FIREFOX_STRIP,
          allowList = if (dropExemptions) emptySet() else DIFF_FIREFOX_ALLOW,
        )
      val bundle =
        LimiIrEngine.linkModules(
          listOf(
            LimiIrEngine.compileSource(IrSource.UTM),
            LimiIrEngine.compileSource(IrSource.UTM_ENHANCED),
            firefox,
            compileBraveCleanUrlsViaRust(DIFF_BRAVE_CLEAN),
            compileBraveQueryFilterViaRust(DIFF_BRAVE_FILTER),
            compileBraveDebounceViaRust(DIFF_BRAVE_DEBOUNCE),
            compileClearUrlsViaRust(DIFF_CLEAR_URLS),
          ),
        )
      return LimiIrRuntime(bundle)
    }
  }
}

private val DIFF_RULE_NAMES =
  listOf(
    "utm",
    "utmEnhanced",
    "firefox",
    "braveCleanUrls",
    "braveDebounce",
    "braveQueryFilter",
    "clearUrls",
  )

private fun diffToggleGen() =
  g.objectOf(
    "kind" to g.constant("toggle"),
    "rule" to g.element(DIFF_RULE_NAMES.map { jsonStr(it) }),
    "enabled" to g.bool(),
  )

private fun diffCompareGen() =
  g.objectOf(
    "kind" to g.constant("compareUrl"),
    "scheme" to g.element(jsonStr("https://"), jsonStr("http://"), jsonStr("")),
    "host" to
      g.element(
        jsonStr("example.com"),
        jsonStr("www.amazon.com"),
        jsonStr("smile.amazon.com"),
        jsonStr("www.googleadservices.com"),
      ),
    "path" to
      g.element(
        jsonStr("/dp/B001/ref=sr_1_1"),
        jsonStr("/gp/keep/ref=nav_1"),
        jsonStr("/article"),
      ),
    "wrapper" to
      g.element(
        jsonStr("none"),
        jsonStr("redirect"),
        jsonStr("base64"),
        jsonStr("regexPath"),
        jsonStr("regexTemplate"),
      ),
    "includeFragment" to g.bool(),
    "uppercase" to g.bool(),
  )

/**
 * Anomaly Tear differential equivalence model verifying that Limi IR + Linker + Host-indexed
 * Runtime produces bit-for-bit identical output to the legacy multi-adapter pipeline across every
 * randomized rule combination and URL shape.
 */
class LimiIrDifferentialTearTest : TearTest<DifferentialOracleState> {
  override fun info(): TestInfo =
    TestInfo(
      id = LIMI_IR_DIFF_TEST_ID,
      description =
        "Differential equivalence oracle comparing Limi IR Runtime vs legacy sequential adapters across randomized rule subsets",
      maxSteps = 14,
      bug = LIMI_IR_DIFF_PLANTED_BUG,
      hosts = listOf("diff"),
    )

  override fun hosts(): Map<String, (HostCtx) -> TearHostApp> =
    mapOf("diff" to { ctx -> LimiIrDifferentialHostApp(ctx.bug) })

  override fun state(): DifferentialOracleState = DifferentialOracleState()

  override fun encodeState(state: DifferentialOracleState): JsonValue =
    jsonObj(
      "utm" to jsonBool(state.utm),
      "utmEnhanced" to jsonBool(state.utmEnhanced),
      "firefox" to jsonBool(state.firefox),
      "braveCleanUrls" to jsonBool(state.braveCleanUrls),
      "braveDebounce" to jsonBool(state.braveDebounce),
      "braveQueryFilter" to jsonBool(state.braveQueryFilter),
      "clearUrls" to jsonBool(state.clearUrls),
      "checksExecuted" to jsonInt(state.checksExecuted),
    )

  override fun choices(w: World<DifferentialOracleState>): List<Choice> =
    listOf(
      Choice.generated("toggle", diffToggleGen(), weight = 2),
      Choice.generated("compareUrl", diffCompareGen(), weight = 4),
    )

  override fun act(w: World<DifferentialOracleState>, action: JsonValue) {
    w.send("diff", action)
  }

  override fun reply(w: World<DifferentialOracleState>, sent: Sent, reply: JsonValue) {
    val obj = reply.asObject ?: throw TestFailure.assertion("reply-object", "reply not object")
    when (obj["kind"]?.asString) {
      "toggle" -> {
        val rule = obj["rule"]?.asString ?: ""
        val enabled = obj["enabled"]?.asBool ?: false
        w.state.applyToggle(rule, enabled)
      }

      "compareUrl" -> {
        val input = obj["input"]?.asString ?: ""
        val legacyOut = obj["legacyOut"]?.asString ?: ""
        val irOut = obj["irOut"]?.asString ?: ""
        val irTwice = obj["irTwice"]?.asString ?: ""

        w.state.checksExecuted += 1

        assertCond(
          irOut == legacyOut,
          "ir-matches-legacy",
          "Limi IR diverged from legacy on '$input' under ${w.state.toRuleConfig()}: ir='$irOut' legacy='$legacyOut'",
        )
        expect(irTwice, "ir-idempotent").toEqual(jsonStr(irOut))
      }
    }
  }

  override fun check(w: World<DifferentialOracleState>) {
    if (w.state.checksExecuted > 0) w.collect("differential-checked")
    if (w.state.firefox) w.collect("firefox-active")
    if (w.state.clearUrls) w.collect("clearurls-active")
  }
}
