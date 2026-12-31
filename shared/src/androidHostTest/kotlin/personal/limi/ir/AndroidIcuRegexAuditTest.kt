package personal.limi.ir

import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import personal.limi.ir.adapters.BraveIrAdapter
import personal.limi.ir.adapters.ClearUrlsIrAdapter
import personal.limi.ir.adapters.UntrackerIrAdapter
import personal.limi.ir.linker.LimiIrLinker
import personal.limi.ir.model.IrAction
import personal.limi.ir.model.IrBundle
import personal.limi.ir.model.IrHostMatcher
import personal.limi.ir.model.IrParamMatcher
import personal.limi.ir.model.IrRedirectExtractor
import personal.limi.ir.model.IrUrlMatcher
import personal.limi.ir.runtime.LimiIrRuntime
import personal.limi.logic.rules.cloud.brave.DebounceRule
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsCatalog
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsProvider

/**
 * Redundant Android ICU regex syntax audit.
 *
 * OpenJDK's `java.util.regex.Pattern` silently accepts constructs (such as bare unescaped `{`, `}`,
 * `]` outside quantifiers/character classes) that Android ART's ICU regex engine (`uregex_open`)
 * rejects at runtime with `PatternSyntaxException: Syntax error in regexp pattern`
 * (`U_REGEX_RULE_SYNTAX`). This suite audits every static regex in Limi IR and every dynamic regex
 * emitted from the real Untracker corpus under strict Android ICU syntax rules.
 */
class AndroidIcuRegexAuditTest {

  @Test
  fun selfCheckRejectsUnescapedClosingBraceLikeAndroidIcu() {
    val buggyPattern =
      """const\s+path\s*=\s*\$\.getEncodedPath\(url\)\s*;\s*if\s*\(\s*path\s*!==\s*newPath\s*\)\s*\{\s*url\s*=\s*newPath\s*;\s*}"""
    val error = validateAndroidIcuSyntax(buggyPattern)
    assertTrue(
      "ICU validator must reject unescaped '}' (got: $error)",
      error != null && error.contains("unescaped '}'"),
    )
  }

  @Test
  fun allStaticIrAdapterAndRuntimeRegexesPassAndroidIcuAudit() {
    val allStaticPatterns =
      UntrackerIrAdapter.STATIC_REGEX_PATTERNS + LimiIrRuntime.STATIC_REGEX_PATTERNS

    assertTrue("Expected non-empty static regex registry", allStaticPatterns.size >= 13)
    for ((name, pattern) in allStaticPatterns) {
      assertAndroidIcuValid(name, pattern)
    }
  }

  @Test
  fun allCompiledRealUntrackerAndCloudIrBundleRegexesPassAndroidIcuAudit() {
    val untrackerSource = UntrackerTestFixture.loadRealBuiltinRuleList()
    val untrackerModule = UntrackerIrAdapter.compile(untrackerSource, upstreamVersion = "fixture")
    val braveDebounce =
      BraveIrAdapter.compileDebounce(
        listOf(
          DebounceRule(
            include = listOf("*://amp.example/*"),
            action = "regex-path",
            param = "^/c/s/(.+)$",
          ),
          DebounceRule(
            include = listOf("*://tpl.example/*"),
            action = "regex-path-template",
            param = "^/r/([^/]+)/(.+)$",
            redirect_url_template = "https://$1/$2",
          ),
        ),
      )
    val clearUrls =
      ClearUrlsIrAdapter.compile(
        ClearUrlsCatalog(
          providers =
            mapOf(
              "amazon" to
                ClearUrlsProvider(
                  urlPattern = "^https?://(?:[a-z0-9-]+\\.)*?amazon(?:\\.[a-z]{2,}){1,2}",
                  rules = listOf("pd_rd_.*", "pf_rd_[a-z]+"),
                  rawRules = listOf("/ref=[^/?#]*"),
                  redirections =
                    listOf("^https?://amazon\\.com/gp/redirect\\.html\\?location=([^&]+)"),
                  exceptions = listOf("^https?://(?:www\\.)?amazon\\.com/gp/cart"),
                ),
            ),
        ),
      )

    val bundle = LimiIrLinker.link(listOf(untrackerModule, braveDebounce, clearUrls))
    val emittedPatterns = collectBundleRegexPatterns(bundle)
    assertTrue(
      "Expected many emitted regexes from Untracker + cloud corpus",
      emittedPatterns.size >= 40,
    )

    for ((name, pattern) in emittedPatterns) {
      assertAndroidIcuValid(name, pattern)
    }
  }

  private fun assertAndroidIcuValid(name: String, pattern: String) {
    runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }
      .onFailure { e -> fail("$name failed JVM Regex compilation: ${e.message}\npattern=$pattern") }

    val icuError = validateAndroidIcuSyntax(pattern)
    if (icuError != null) {
      fail("$name failed Android ICU syntax check: $icuError\npattern=$pattern")
    }
  }

  private fun collectBundleRegexPatterns(bundle: IrBundle): List<Pair<String, String>> {
    val result = ArrayList<Pair<String, String>>()
    fun visitMatcher(prefix: String, matcher: IrUrlMatcher) {
      when (matcher) {
        IrUrlMatcher.AnyUrl -> Unit
        is IrUrlMatcher.FullRegex -> result += "$prefix.fullRegex" to matcher.pattern
        is IrUrlMatcher.Structured -> {
          if (matcher.host is IrHostMatcher.RegexHost) {
            result += "$prefix.hostRegex" to matcher.host.pattern
          }
          matcher.pathRegex?.let { result += "$prefix.pathRegex" to it }
          matcher.queryRegex?.let { result += "$prefix.queryRegex" to it }
          matcher.fragmentRegex?.let { result += "$prefix.fragmentRegex" to it }
        }
      }
    }

    for (rule in bundle.rules) {
      visitMatcher(rule.id, rule.scope)
      rule.excludes.forEachIndexed { idx, ex -> visitMatcher("${rule.id}.exclude[$idx]", ex) }
      when (val action = rule.action) {
        is IrAction.StripParam -> {
          if (action.matcher is IrParamMatcher.RegexParam) {
            result += "${rule.id}.stripKey" to action.matcher.pattern
          }
          action.valuePattern?.let { result += "${rule.id}.stripValue" to it }
        }
        is IrAction.RetainParams -> {
          action.retainKeyRegex?.let { result += "${rule.id}.retainKey" to it }
        }
        is IrAction.RawRewrite -> result += "${rule.id}.rawRewrite" to action.pattern
        is IrAction.PathRewrite -> result += "${rule.id}.pathRewrite" to action.pattern
        is IrAction.UnwrapRedirect ->
          when (val ex = action.extractor) {
            is IrRedirectExtractor.PathRegex -> result += "${rule.id}.pathRedirect" to ex.pattern
            is IrRedirectExtractor.UrlRegexCapture ->
              result += "${rule.id}.urlRedirect" to ex.pattern
            is IrRedirectExtractor.NetworkBodyRegex ->
              result += "${rule.id}.bodyRedirect" to ex.pattern
            else -> Unit
          }
        is IrAction.HostRewrite -> Unit
      }
    }
    return result
  }

  /**
   * Enforces Android ICU (`uregex_open`) syntax rules that are stricter than OpenJDK
   * `java.util.regex.Pattern`:
   * - No bare unescaped `{` or `}` outside valid `{m}`, `{m,}`, `{m,n}` quantifiers
   * - No bare unescaped `]` outside character classes
   * - Balanced `[...]` and `(...)`
   * - No unbounded quantifiers (`*`, `+`) directly inside lookbehind `(?<=...)` / `(?<!...)`
   */
  private fun validateAndroidIcuSyntax(pattern: String): String? {
    var i = 0
    val len = pattern.length
    var inCharClass = false
    var parenDepth = 0
    val lookbehindDepths = ArrayDeque<Int>()

    while (i < len) {
      val c = pattern[i]
      if (c == '\\') {
        if (i + 1 >= len) return "trailing escape '\\' at offset $i"
        val next = pattern[i + 1]
        if (next == 'Q') {
          val endQuote = pattern.indexOf("\\E", i + 2)
          if (endQuote < 0) return "unterminated \\Q...\\E at offset $i"
          i = endQuote + 2
          continue
        }
        i += 2
        continue
      }

      if (inCharClass) {
        if (c == ']') {
          inCharClass = false
        }
        i++
        continue
      }

      when (c) {
        '[' -> {
          inCharClass = true
          // Leading `^` and/or literal `]` right at the start of `[...]` is valid in ICU
          if (i + 1 < len && pattern[i + 1] == '^') i++
          if (i + 1 < len && pattern[i + 1] == ']') i++
        }
        ']' -> return "unescaped ']' outside character class at offset $i"
        '(' -> {
          parenDepth++
          if (pattern.startsWith("(?<=", i) || pattern.startsWith("(?<!", i)) {
            lookbehindDepths.addLast(parenDepth)
            i += 3
          }
        }
        ')' -> {
          if (lookbehindDepths.lastOrNull() == parenDepth) {
            lookbehindDepths.removeLast()
          }
          parenDepth--
          if (parenDepth < 0) return "unmatched ')' at offset $i"
        }
        '{' -> {
          val closeBrace = pattern.indexOf('}', i + 1)
          if (closeBrace < 0) return "unescaped '{' without matching '}' at offset $i"
          val quant = pattern.substring(i + 1, closeBrace)
          val validQuant = Regex("""^\d+(?:,\d*)?$""").matches(quant)
          if (!validQuant) {
            return "unescaped '{' with non-quantifier body '{$quant}' at offset $i"
          }
          if (lookbehindDepths.isNotEmpty() && quant.endsWith(",")) {
            return "unbounded quantifier '{$quant}' inside lookbehind at offset $i"
          }
          i = closeBrace
        }
        '}' -> return "unescaped '}' outside quantifier at offset $i"
        '*',
        '+' -> {
          if (lookbehindDepths.isNotEmpty()) {
            return "unbounded quantifier '$c' inside lookbehind at offset $i"
          }
        }
      }
      i++
    }

    if (inCharClass) return "unterminated character class '['"
    if (parenDepth != 0) return "unbalanced parentheses (remaining depth=$parenDepth)"
    return null
  }
}
