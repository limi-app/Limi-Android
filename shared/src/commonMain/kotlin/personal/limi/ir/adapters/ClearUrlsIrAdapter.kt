package personal.limi.ir.adapters

import personal.limi.ir.model.IrAction
import personal.limi.ir.model.IrCompileDiagnostic
import personal.limi.ir.model.IrModule
import personal.limi.ir.model.IrParamMatcher
import personal.limi.ir.model.IrParamTarget
import personal.limi.ir.model.IrRedirectExtractor
import personal.limi.ir.model.IrRule
import personal.limi.ir.model.IrRuleGroupInfo
import personal.limi.ir.model.IrRuleProvenance
import personal.limi.ir.model.IrSource
import personal.limi.ir.model.IrUrlMatcher
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsCatalog

/**
 * Compiles a [ClearUrlsCatalog] into a declarative [IrModule], preserving every non-complete
 * provider as a user-toggleable [IrRuleGroupInfo] and lowering literal parameter rules into exact
 * matchers for cross-source deduplication.
 */
object ClearUrlsIrAdapter {

  private const val REDIRECT_BASE_PRIORITY = 100_000
  private val LITERAL_PARAM_KEY_REGEX = Regex("^[a-zA-Z0-9_-]+$")

  fun compile(catalog: ClearUrlsCatalog, upstreamVersion: String = ""): IrModule {
    val source = IrSource.CLEAR_URLS
    val irRules = ArrayList<IrRule>()
    val groups = ArrayList<IrRuleGroupInfo>()
    val diagnostics = ArrayList<IrCompileDiagnostic>()
    var redirectSeq = 0

    for ((providerName, provider) in catalog.providers) {
      if (provider.completeProvider) continue
      if (provider.urlPattern.isBlank()) continue
      if (!isValidRegex(provider.urlPattern)) {
        diagnostics +=
          IrCompileDiagnostic(
            sourceId = source.id,
            groupKey = providerName,
            message = "Invalid urlPattern regex: ${provider.urlPattern}",
          )
        continue
      }

      val scope = IrUrlMatcher.FullRegex(pattern = provider.urlPattern, caseInsensitive = true)
      val excludes =
        provider.exceptions
          .filter { it.isNotBlank() && isValidRegex(it) }
          .map { IrUrlMatcher.FullRegex(pattern = it, caseInsensitive = true) }
      val provenance =
        listOf(
          IrRuleProvenance(
            sourceBit = source.bit,
            groupKey = providerName,
            defaultEnabled = true,
          ),
        )

      var providerRuleCount = 0

      // 1. Redirections
      for ((idx, pattern) in provider.redirections.withIndex()) {
        if (pattern.isBlank() || !isValidRegex(pattern)) continue
        irRules +=
          IrRule(
            id = "clear_urls:$providerName:redirect:$idx",
            scope = scope,
            excludes = excludes,
            action =
              IrAction.UnwrapRedirect(
                extractor =
                  IrRedirectExtractor.UrlRegexCapture(
                    pattern = pattern,
                    recursivePercentDecode = true,
                  ),
                allowedSchemes = setOf("http", "https"),
              ),
            sourceMask = source.mask,
            provenances = provenance,
            priority = REDIRECT_BASE_PRIORITY - redirectSeq++,
          )
        providerRuleCount++
      }

      // 2. Raw URL rewrites
      for ((idx, pattern) in provider.rawRules.withIndex()) {
        if (pattern.isBlank() || !isValidRegex(pattern)) continue
        irRules +=
          IrRule(
            id = "clear_urls:$providerName:raw:$idx",
            scope = scope,
            excludes = excludes,
            action =
              IrAction.RawRewrite(
                pattern = pattern,
                replacement = "",
                caseInsensitive = true,
              ),
            sourceMask = source.mask,
            provenances = provenance,
          )
        providerRuleCount++
      }

      // 3. Query & fragment field rules (`rules` + `referralMarketing`)
      val fieldPatterns = provider.rules + provider.referralMarketing
      for ((idx, pattern) in fieldPatterns.withIndex()) {
        if (pattern.isBlank() || !isValidRegex(pattern)) continue
        val paramMatcher =
          if (LITERAL_PARAM_KEY_REGEX.matches(pattern)) {
            IrParamMatcher.Exact(pattern.lowercase())
          } else {
            IrParamMatcher.RegexParam(pattern = pattern, caseInsensitive = true)
          }
        irRules +=
          IrRule(
            id = "clear_urls:$providerName:field:$idx",
            scope = scope,
            excludes = excludes,
            action =
              IrAction.StripParam(
                matcher = paramMatcher,
                target = IrParamTarget.BOTH,
              ),
            sourceMask = source.mask,
            provenances = provenance,
          )
        providerRuleCount++
      }

      if (providerRuleCount > 0) {
        groups +=
          IrRuleGroupInfo(
            sourceId = source.id,
            groupKey = providerName,
            name = providerName,
            description = "",
            defaultEnabled = true,
            ruleCount = providerRuleCount,
            supported = true,
          )
      }
    }

    return IrModule(
      source = source,
      upstreamVersion = upstreamVersion,
      groups = groups,
      rules = irRules,
      diagnostics = diagnostics,
    )
  }

  private fun isValidRegex(pattern: String): Boolean = runCatching {
    Regex(pattern, RegexOption.IGNORE_CASE)
  }
    .isSuccess
}
