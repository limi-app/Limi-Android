package personal.limi.ir.adapters

import personal.limi.ir.model.IrAction
import personal.limi.ir.model.IrCompileDiagnostic
import personal.limi.ir.model.IrHostMatcher
import personal.limi.ir.model.IrModule
import personal.limi.ir.model.IrParamMatcher
import personal.limi.ir.model.IrParamTarget
import personal.limi.ir.model.IrRedirectExtractor
import personal.limi.ir.model.IrRule
import personal.limi.ir.model.IrRuleProvenance
import personal.limi.ir.model.IrSource
import personal.limi.ir.model.IrUrlMatcher
import personal.limi.logic.rules.cloud.brave.BraveQueryRule
import personal.limi.logic.rules.cloud.brave.DebounceRule

/**
 * Compiles Brave's three rule lists (`clean-urls.json`, `query-filter.json`, `debounce.json`) into
 * declarative [IrModule]s.
 */
object BraveIrAdapter {

  private const val DEBOUNCE_BASE_PRIORITY = 200_000
  private val ALLOWED_DEBOUNCE_SCHEMES = setOf("http", "https")

  fun compileCleanUrls(rules: List<BraveQueryRule>, upstreamVersion: String = ""): IrModule =
    compileQueryRules(IrSource.BRAVE_CLEAN_URLS, rules, upstreamVersion)

  fun compileQueryFilter(rules: List<BraveQueryRule>, upstreamVersion: String = ""): IrModule =
    compileQueryRules(IrSource.BRAVE_QUERY_FILTER, rules, upstreamVersion)

  fun compileDebounce(rules: List<DebounceRule>, upstreamVersion: String = ""): IrModule {
    val source = IrSource.BRAVE_DEBOUNCE
    val provenance = listOf(IrRuleProvenance(sourceBit = source.bit))
    val irRules = ArrayList<IrRule>()
    val diagnostics = ArrayList<IrCompileDiagnostic>()
    var redirectSeq = 0

    for ((ruleIdx, rule) in rules.withIndex()) {
      val action = buildDebounceAction(rule)
      if (action == null) {
        if (!rule.action.isNullOrBlank()) {
          diagnostics +=
            IrCompileDiagnostic(
              sourceId = source.id,
              message = "Unsupported or incomplete debounce rule #$ruleIdx (action=${rule.action})",
            )
        }
        continue
      }

      val includes = rule.include.mapNotNull(::parseUrlPatternToIr)
      if (includes.isEmpty()) continue
      val excludes = rule.exclude.mapNotNull(::parseUrlPatternToIr)

      for ((incIdx, incScope) in includes.withIndex()) {
        irRules +=
          IrRule(
            id = "${source.id}:$ruleIdx:$incIdx",
            scope = incScope,
            excludes = excludes,
            action = action,
            sourceMask = source.mask,
            provenances = provenance,
            priority = DEBOUNCE_BASE_PRIORITY - redirectSeq++,
          )
      }
    }

    return IrModule(
      source = source,
      upstreamVersion = upstreamVersion,
      rules = irRules,
      diagnostics = diagnostics,
    )
  }

  private fun compileQueryRules(
    source: IrSource,
    rules: List<BraveQueryRule>,
    upstreamVersion: String,
  ): IrModule {
    val provenance = listOf(IrRuleProvenance(sourceBit = source.bit))
    val irRules = ArrayList<IrRule>()

    for ((ruleIdx, rule) in rules.withIndex()) {
      val params = rule.normalizedParams
      if (params.isEmpty()) continue

      val includes = rule.include.mapNotNull(::parseUrlPatternToIr)
      if (includes.isEmpty()) continue
      val excludes = rule.exclude.mapNotNull(::parseUrlPatternToIr)

      for ((incIdx, incScope) in includes.withIndex()) {
        for (param in params) {
          irRules +=
            IrRule(
              id = "${source.id}:$ruleIdx:$incIdx:$param",
              scope = incScope,
              excludes = excludes,
              action =
                IrAction.StripParam(
                  matcher = IrParamMatcher.Exact(param),
                  target = IrParamTarget.QUERY,
                ),
              sourceMask = source.mask,
              provenances = provenance,
            )
        }
      }
    }

    return IrModule(
      source = source,
      upstreamVersion = upstreamVersion,
      rules = irRules,
    )
  }

  private fun buildDebounceAction(rule: DebounceRule): IrAction.UnwrapRedirect? {
    val actionRaw = rule.action?.trim() ?: return null
    if (actionRaw.isEmpty()) return null
    val tokens = actionRaw.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    return when {
      "redirect" in tokens -> {
        val paramName = rule.param?.takeIf { it.isNotBlank() } ?: return null
        IrAction.UnwrapRedirect(
          extractor =
            IrRedirectExtractor.QueryParam(
              param = paramName,
              base64Url = "base64" in tokens,
            ),
          allowedSchemes = ALLOWED_DEBOUNCE_SCHEMES,
          preserveOuterQuery = false,
        )
      }
      tokens == listOf("regex-path") -> {
        val pattern = rule.param?.takeIf { it.isNotBlank() } ?: return null
        if (runCatching { Regex(pattern) }.isFailure) return null
        val scheme = rule.prepend_scheme?.trim()?.ifEmpty { null } ?: "https"
        IrAction.UnwrapRedirect(
          extractor =
            IrRedirectExtractor.PathRegex(
              pattern = pattern,
              prependScheme = scheme,
              template = null,
            ),
          allowedSchemes = ALLOWED_DEBOUNCE_SCHEMES,
          preserveOuterQuery = true,
        )
      }
      tokens == listOf("regex-path-template") -> {
        val pattern = rule.param?.takeIf { it.isNotBlank() } ?: return null
        val template = rule.redirect_url_template?.takeIf { it.isNotBlank() } ?: return null
        if (runCatching { Regex(pattern) }.isFailure) return null
        IrAction.UnwrapRedirect(
          extractor =
            IrRedirectExtractor.PathRegex(
              pattern = pattern,
              prependScheme = "https",
              template = template,
            ),
          allowedSchemes = ALLOWED_DEBOUNCE_SCHEMES,
          preserveOuterQuery = true,
        )
      }
      else -> null
    }
  }

  /** Converts a Brave Chrome Match Pattern string into a declarative [IrUrlMatcher]. */
  internal fun parseUrlPatternToIr(pattern: String): IrUrlMatcher? {
    val trimmed = pattern.trim()
    val schemeSep = trimmed.indexOf("://")
    if (schemeSep <= 0) return null

    val schemePattern = trimmed.substring(0, schemeSep).lowercase()
    val schemes = if (schemePattern == "*") emptyList() else listOf(schemePattern)

    val rest = trimmed.substring(schemeSep + 3)
    val slashIdx = rest.indexOf('/')
    val hostPattern = (if (slashIdx < 0) rest else rest.substring(0, slashIdx)).lowercase()
    if (hostPattern.isEmpty()) return null

    val hostMatcher =
      when {
        hostPattern == "*" -> IrHostMatcher.AnyHost
        '*' !in hostPattern -> IrHostMatcher.Exact(hostPattern)
        hostPattern.startsWith("*.") && '*' !in hostPattern.substring(2) ->
          IrHostMatcher.Suffix(hostPattern.substring(2))
        else -> IrHostMatcher.Glob(hostPattern)
      }

    val pathPattern = if (slashIdx < 0) "" else rest.substring(slashIdx)
    val pathQueryGlob = pathPattern.takeIf { it.isNotEmpty() && it != "/*" && it != "*" }

    return if (schemes.isEmpty() && hostMatcher == IrHostMatcher.AnyHost && pathQueryGlob == null) {
      IrUrlMatcher.AnyUrl
    } else {
      IrUrlMatcher.Structured(
        schemes = schemes,
        host = hostMatcher,
        pathQueryGlob = pathQueryGlob,
      )
    }
  }
}
