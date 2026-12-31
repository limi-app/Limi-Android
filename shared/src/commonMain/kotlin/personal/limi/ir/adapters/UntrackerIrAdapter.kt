/*
 * Upstream rule format derived from zhanghai/Untracker (BuiltinRuleList.kt),
 * Copyright 2023 Google LLC, licensed under the Apache License, Version 2.0.
 */
package personal.limi.ir.adapters

import personal.limi.ir.model.IrAction
import personal.limi.ir.model.IrCompileDiagnostic
import personal.limi.ir.model.IrHostMatcher
import personal.limi.ir.model.IrModule
import personal.limi.ir.model.IrParamMatcher
import personal.limi.ir.model.IrParamTarget
import personal.limi.ir.model.IrRedirectExtractor
import personal.limi.ir.model.IrRule
import personal.limi.ir.model.IrRuleGroupInfo
import personal.limi.ir.model.IrRuleProvenance
import personal.limi.ir.model.IrSource
import personal.limi.ir.model.IrUrlMatcher

object UntrackerRuleKeys {
  const val RULES = "cloud_untracker_rules"
  const val VERSION_HASH = "cloud_untracker_version_hash"
}

/** Parsed rule definition extracted from `zhanghai/Untracker`'s `BuiltinRuleList.kt`. */
data class UntrackerSourceRule(
  val id: String,
  val name: String,
  val description: String,
  val script: String,
  val enabled: Boolean = true,
)

/**
 * Compiles `zhanghai/Untracker`'s `BuiltinRuleList.kt` directly into a declarative [IrModule] on
 * device with zero JavaScript engine dependency.
 *
 * Every upstream `Rule(...)` becomes a granular [IrRuleGroupInfo] keyed by its stable UUID. Rules
 * whose scripts contain only declarative `$` primitives transpile losslessly into Limi IR; custom
 * algorithmic JS rules (e.g. `Bilibili BV` BigInt conversion) are gracefully marked `supported =
 * false` with an [IrCompileDiagnostic].
 */
object UntrackerIrAdapter {

  private const val REDIRECT_BASE_PRIORITY = 150_000
  private val ALLOWED_HTTP_SCHEMES = setOf("http", "https")

  internal const val LITERAL_KEY_PATTERN = "^[a-zA-Z0-9_-]+$"
  internal const val LITERAL_ALTERNATION_PATTERN = "^[a-zA-Z0-9_-]+(?:\\|[a-zA-Z0-9_-]+)*$"
  internal const val UNSUPPORTED_JS_CONSTRUCT_PATTERN = """\bfunction\b|\bBigInt\b"""
  internal const val WHILE_TRUE_LOOP_PATTERN = """^while\s*\(\s*true\s*\)\s*\{"""
  internal const val PATH_REPLACE_BLOCK_PATTERN =
    """const\s+path\s*=\s*\$\.getEncodedPath\(url\)\s*;\s*const\s+newPath\s*=\s*path\.replace\((/.*?/[a-z]*)\s*,\s*('(?:\\.|[^'])*'|"(?:\\.|[^"])*")\)\s*;\s*if\s*\(\s*path\s*!==\s*newPath\s*\)\s*\{\s*url\s*=\s*\$\.setEncodedPath\(url\s*,\s*newPath\)\s*;\s*\}"""
  internal const val INLINE_PATH_REPLACE_PATTERN =
    """^\$\.getEncodedPath\(url\)\.replace\((/.*?/[a-z]*)\s*,\s*('(?:\\.|[^'])*'|"(?:\\.|[^"])*")\)$"""
  internal const val PATH_PREFIX_CONCAT_PATTERN =
    """^('(?:\\.|[^'])*'|"(?:\\.|[^"])*")\s*\+\s*\$\.getEncodedPath\(url\)$"""

  private val LITERAL_KEY_REGEX = Regex(LITERAL_KEY_PATTERN)
  private val LITERAL_ALTERNATION_REGEX = Regex(LITERAL_ALTERNATION_PATTERN)
  private val UNSUPPORTED_JS_CONSTRUCT_REGEX = Regex(UNSUPPORTED_JS_CONSTRUCT_PATTERN)
  private val WHILE_TRUE_LOOP_REGEX = Regex(WHILE_TRUE_LOOP_PATTERN)
  private val PATH_REPLACE_BLOCK_REGEX =
    Regex(PATH_REPLACE_BLOCK_PATTERN, RegexOption.DOT_MATCHES_ALL)
  private val INLINE_PATH_REPLACE_REGEX = Regex(INLINE_PATH_REPLACE_PATTERN)
  private val PATH_PREFIX_CONCAT_REGEX = Regex(PATH_PREFIX_CONCAT_PATTERN)

  internal val STATIC_REGEX_PATTERNS: List<Pair<String, String>> =
    listOf(
      "UntrackerIrAdapter.LITERAL_KEY_PATTERN" to LITERAL_KEY_PATTERN,
      "UntrackerIrAdapter.LITERAL_ALTERNATION_PATTERN" to LITERAL_ALTERNATION_PATTERN,
      "UntrackerIrAdapter.UNSUPPORTED_JS_CONSTRUCT_PATTERN" to UNSUPPORTED_JS_CONSTRUCT_PATTERN,
      "UntrackerIrAdapter.WHILE_TRUE_LOOP_PATTERN" to WHILE_TRUE_LOOP_PATTERN,
      "UntrackerIrAdapter.PATH_REPLACE_BLOCK_PATTERN" to PATH_REPLACE_BLOCK_PATTERN,
      "UntrackerIrAdapter.INLINE_PATH_REPLACE_PATTERN" to INLINE_PATH_REPLACE_PATTERN,
      "UntrackerIrAdapter.PATH_PREFIX_CONCAT_PATTERN" to PATH_PREFIX_CONCAT_PATTERN,
    )

  fun compile(kotlinSource: String, upstreamVersion: String = ""): IrModule {
    val parsedRules = parseBuiltinRuleList(kotlinSource)
    return compileRules(parsedRules, upstreamVersion)
  }

  fun compileRules(
    parsedRules: List<UntrackerSourceRule>,
    upstreamVersion: String = "",
  ): IrModule {
    val source = IrSource.UNTRACKER
    val irRules = ArrayList<IrRule>()
    val groups = ArrayList<IrRuleGroupInfo>()
    val diagnostics = ArrayList<IrCompileDiagnostic>()
    val redirectSeq = intArrayOf(0)

    for (rule in parsedRules) {
      val provenance =
        listOf(
          IrRuleProvenance(
            sourceBit = source.bit,
            groupKey = rule.id,
            defaultEnabled = rule.enabled,
          ),
        )
      val compiled = transpileScript(rule, provenance, redirectSeq)
      if (compiled != null && compiled.isNotEmpty()) {
        irRules += compiled
        groups +=
          IrRuleGroupInfo(
            sourceId = source.id,
            groupKey = rule.id,
            name = rule.name,
            description = rule.description,
            defaultEnabled = rule.enabled,
            ruleCount = compiled.size,
            supported = true,
          )
      } else {
        groups +=
          IrRuleGroupInfo(
            sourceId = source.id,
            groupKey = rule.id,
            name = rule.name,
            description = rule.description,
            defaultEnabled = rule.enabled,
            ruleCount = 0,
            supported = false,
          )
        diagnostics +=
          IrCompileDiagnostic(
            sourceId = source.id,
            groupKey = rule.id,
            message =
              "Rule '${rule.name}' (${rule.id}) uses non-declarative JavaScript and cannot be compiled to Limi IR",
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

  // region Kotlin BuiltinRuleList.kt parser

  /** Parses every `Rule(...)` declaration out of `BuiltinRuleList.kt`. */
  internal fun parseBuiltinRuleList(source: String): List<UntrackerSourceRule> {
    val results = ArrayList<UntrackerSourceRule>()
    var i = 0
    val len = source.length

    while (i < len) {
      // Skip comments and string literals outside Rule(...)
      when {
        source.startsWith("//", i) -> {
          val nl = source.indexOf('\n', i + 2)
          i = if (nl < 0) len else nl + 1
          continue
        }
        source.startsWith("/*", i) -> {
          val end = source.indexOf("*/", i + 2)
          i = if (end < 0) len else end + 2
          continue
        }
        source.startsWith("\"\"\"", i) -> {
          val end = source.indexOf("\"\"\"", i + 3)
          i = if (end < 0) len else end + 3
          continue
        }
        source[i] == '"' -> {
          i = skipQuotedString(source, i, '"')
          continue
        }
      }

      if (source.startsWith("Rule", i)) {
        val beforeOk = i == 0 || !isIdentChar(source[i - 1])
        var after = i + 4
        while (after < len && source[after].isWhitespace()) after++
        if (beforeOk && after < len && source[after] == '(') {
          val closeIdx = findMatchingDelimiter(source, after, '(', ')')
          if (closeIdx > after) {
            val argsText = source.substring(after + 1, closeIdx)
            parseRuleArgs(argsText)?.let { results += it }
            i = closeIdx + 1
            continue
          }
        }
      }
      i++
    }
    return results
  }

  private fun parseRuleArgs(argsText: String): UntrackerSourceRule? {
    val entries = splitTopLevelCommas(argsText)
    var id: String? = null
    var name: String? = null
    var description = ""
    var script: String? = null
    var enabled = true

    for (entry in entries) {
      val cleaned = stripLeadingComments(entry).trim()
      if (cleaned.isEmpty()) continue
      val eqIdx = cleaned.indexOf('=')
      if (eqIdx <= 0) continue
      val key = cleaned.substring(0, eqIdx).trim()
      val rawValue = cleaned.substring(eqIdx + 1).trim()
      when (key) {
        "id" -> id = parseKotlinStringExpr(rawValue)
        "name" -> name = parseKotlinStringExpr(rawValue)
        "description" -> description = parseKotlinStringExpr(rawValue) ?: ""
        "script" -> script = parseKotlinStringExpr(rawValue)
        "enabled" -> enabled = rawValue != "false"
      }
    }

    if (id.isNullOrBlank() || name.isNullOrBlank() || script.isNullOrBlank()) return null
    return UntrackerSourceRule(
      id = id,
      name = name,
      description = description,
      script = script,
      enabled = enabled,
    )
  }

  private fun parseKotlinStringExpr(expr: String): String? {
    val trimmed = stripLeadingComments(expr).trim()
    if (trimmed.startsWith("\"\"\"")) {
      val end = trimmed.indexOf("\"\"\"", 3)
      if (end < 0) return null
      val raw = trimmed.substring(3, end)
      val tail = trimmed.substring(end + 3).trim()
      return if (tail.contains(".trimIndent()")) raw.trimIndent() else raw
    }
    if (trimmed.startsWith("\"")) {
      val sb = StringBuilder()
      var i = 1
      while (i < trimmed.length) {
        val c = trimmed[i]
        if (c == '\\' && i + 1 < trimmed.length) {
          when (val next = trimmed[i + 1]) {
            'n' -> sb.append('\n')
            't' -> sb.append('\t')
            'r' -> sb.append('\r')
            '"' -> sb.append('"')
            '\\' -> sb.append('\\')
            '$' -> sb.append('$')
            else -> sb.append(next)
          }
          i += 2
        } else if (c == '"') {
          return sb.toString()
        } else {
          sb.append(c)
          i++
        }
      }
    }
    return null
  }

  private fun stripLeadingComments(text: String): String {
    var i = 0
    while (i < text.length) {
      when {
        text[i].isWhitespace() -> i++
        text.startsWith("//", i) -> {
          val nl = text.indexOf('\n', i + 2)
          i = if (nl < 0) text.length else nl + 1
        }
        text.startsWith("/*", i) -> {
          val end = text.indexOf("*/", i + 2)
          i = if (end < 0) text.length else end + 2
        }
        else -> return text.substring(i)
      }
    }
    return ""
  }

  private fun splitTopLevelCommas(text: String): List<String> {
    val parts = ArrayList<String>()
    var start = 0
    var depth = 0
    var i = 0
    while (i < text.length) {
      when {
        text.startsWith("//", i) -> {
          val nl = text.indexOf('\n', i + 2)
          i = if (nl < 0) text.length else nl + 1
          continue
        }
        text.startsWith("/*", i) -> {
          val end = text.indexOf("*/", i + 2)
          i = if (end < 0) text.length else end + 2
          continue
        }
        text.startsWith("\"\"\"", i) -> {
          val end = text.indexOf("\"\"\"", i + 3)
          i = if (end < 0) text.length else end + 3
          continue
        }
        text[i] == '"' -> {
          i = skipQuotedString(text, i, '"')
          continue
        }
        text[i] == '(' || text[i] == '[' || text[i] == '{' -> depth++
        text[i] == ')' || text[i] == ']' || text[i] == '}' -> if (depth > 0) depth--
        text[i] == ',' && depth == 0 -> {
          parts += text.substring(start, i)
          start = i + 1
        }
      }
      i++
    }
    if (start < text.length) parts += text.substring(start)
    return parts
  }

  // endregion

  // region Declarative JS-to-Limi-IR transpiler

  private fun transpileScript(
    rule: UntrackerSourceRule,
    provenance: List<IrRuleProvenance>,
    redirectSeq: IntArray,
  ): List<IrRule>? {
    val stripped = stripJsComments(rule.script).trim()
    if (stripped.isEmpty()) return null

    // Reject scripts containing custom function declarations or BigInt computation
    if (UNSUPPORTED_JS_CONSTRUCT_REGEX.containsMatchIn(stripped)) return null

    // Unwrap optional `while (true) { ... break; } return url;` loop (Common short links)
    val body = unwrapWhileTrueLoop(stripped) ?: stripped

    // Case 1: Unconditional global statement(s) without leading `if (...)`
    if (!body.startsWith("if")) {
      val actions = parseActionStatements(body) ?: return null
      return emitRulesForScopes(
        rule = rule,
        scopes = listOf(IrUrlMatcher.AnyUrl),
        actions = actions,
        provenance = provenance,
        redirectSeq = redirectSeq,
        branchIdx = 0,
      )
    }

    // Case 2: `if (...) { ... } else if (...) { ... }` chain
    val branches = parseIfElseChain(body) ?: return null
    val emitted = ArrayList<IrRule>()
    for ((branchIdx, branch) in branches.withIndex()) {
      val scopes = parseMatchesDisjunction(branch.condition) ?: return null
      val actions = parseActionStatements(branch.body) ?: return null
      emitted +=
        emitRulesForScopes(
          rule = rule,
          scopes = scopes,
          actions = actions,
          provenance = provenance,
          redirectSeq = redirectSeq,
          branchIdx = branchIdx,
        )
    }
    return emitted.takeIf { it.isNotEmpty() }
  }

  private fun emitRulesForScopes(
    rule: UntrackerSourceRule,
    scopes: List<IrUrlMatcher>,
    actions: List<IrAction>,
    provenance: List<IrRuleProvenance>,
    redirectSeq: IntArray,
    branchIdx: Int,
  ): List<IrRule> {
    val result = ArrayList<IrRule>()
    for ((scopeIdx, scope) in scopes.withIndex()) {
      for ((actIdx, action) in actions.withIndex()) {
        val priority =
          if (action is IrAction.UnwrapRedirect) REDIRECT_BASE_PRIORITY - redirectSeq[0]++ else 0
        result +=
          IrRule(
            id = "untracker:${rule.id}:$branchIdx:$scopeIdx:$actIdx",
            scope = scope,
            action = action,
            sourceMask = IrSource.UNTRACKER.mask,
            provenances = provenance,
            priority = priority,
          )
      }
    }
    return result
  }

  private fun unwrapWhileTrueLoop(script: String): String? {
    val match = WHILE_TRUE_LOOP_REGEX.find(script) ?: return null
    val openBrace = script.indexOf('{', match.range.first)
    val closeBrace = findMatchingDelimiter(script, openBrace, '{', '}')
    if (closeBrace < 0) return null
    val afterLoop = script.substring(closeBrace + 1).trim()
    if (afterLoop.isNotEmpty() && afterLoop != "return url;" && afterLoop != "return url") {
      return null
    }
    var inner = script.substring(openBrace + 1, closeBrace).trim()
    if (inner.endsWith("break;")) {
      inner = inner.removeSuffix("break;").trim()
    } else if (inner.endsWith("break")) {
      inner = inner.removeSuffix("break").trim()
    }
    return inner
  }

  private data class JsIfBranch(val condition: String, val body: String)

  private fun parseIfElseChain(script: String): List<JsIfBranch>? {
    val branches = ArrayList<JsIfBranch>()
    var i = 0
    val len = script.length

    while (i < len) {
      while (i < len && script[i].isWhitespace()) i++
      if (i >= len) break

      if (branches.isNotEmpty()) {
        if (script.startsWith("else", i) && (i + 4 == len || !isIdentChar(script[i + 4]))) {
          i += 4
          while (i < len && script[i].isWhitespace()) i++
        } else {
          // Trailing `return url;` is allowed after an if/else chain
          val rest = script.substring(i).trim()
          return if (rest == "return url;" || rest == "return url") branches else null
        }
      }

      if (!script.startsWith("if", i) || (i + 2 < len && isIdentChar(script[i + 2]))) return null
      i += 2
      while (i < len && script[i].isWhitespace()) i++
      if (i >= len || script[i] != '(') return null

      val condClose = findMatchingDelimiter(script, i, '(', ')')
      if (condClose < 0) return null
      val condition = script.substring(i + 1, condClose).trim()
      i = condClose + 1

      while (i < len && script[i].isWhitespace()) i++
      if (i >= len || script[i] != '{') return null

      val bodyClose = findMatchingDelimiter(script, i, '{', '}')
      if (bodyClose < 0) return null
      val body = script.substring(i + 1, bodyClose).trim()
      i = bodyClose + 1

      branches += JsIfBranch(condition, body)
    }

    return branches.takeIf { it.isNotEmpty() }
  }

  private fun parseMatchesDisjunction(condition: String): List<IrUrlMatcher>? {
    val clauses = splitTopLevelOr(condition)
    if (clauses.isEmpty()) return null
    val matchers = ArrayList<IrUrlMatcher>(clauses.size)
    for (clause in clauses) {
      val trimmed = clause.trim()
      if (!trimmed.startsWith("$.matches(") || !trimmed.endsWith(")")) return null
      val argsText = trimmed.substring("$.matches(".length, trimmed.length - 1)
      val args = splitJsCallArgs(argsText)
      if (args.size < 2 || args.size > 5) return null
      if (args[0].trim() != "url") return null

      val hostPattern = parseNullableJsString(args[1]) ?: return null
      val pathPattern = if (args.size >= 3) parseNullableJsString(args[2]) else NullableStr(null)
      val queryPattern = if (args.size >= 4) parseNullableJsString(args[3]) else NullableStr(null)
      val fragPattern = if (args.size >= 5) parseNullableJsString(args[4]) else NullableStr(null)
      if (pathPattern == null || queryPattern == null || fragPattern == null) return null

      // Validate every regex so malformed patterns fail loudly
      if (hostPattern.value != null && !isValidRegex(hostPattern.value)) return null
      if (pathPattern.value != null && !isValidRegex(pathPattern.value)) return null
      if (queryPattern.value != null && !isValidRegex(queryPattern.value)) return null
      if (fragPattern.value != null && !isValidRegex(fragPattern.value)) return null

      val hostMatcher =
        if (hostPattern.value == null) IrHostMatcher.AnyHost
        else IrHostMatcher.RegexHost(hostPattern.value)

      matchers +=
        IrUrlMatcher.Structured(
          host = hostMatcher,
          pathRegex = pathPattern.value,
          queryRegex = queryPattern.value,
          fragmentRegex = fragPattern.value,
        )
    }
    return matchers
  }

  private fun parseActionStatements(body: String): List<IrAction>? {
    val trimmed = body.trim()
    if (trimmed.isEmpty()) return null

    // Special multi-statement pattern A: Network manual redirect (3xx Location)
    if (
      trimmed.contains("$.fetch(url") &&
        trimmed.contains("redirect: 'manual'") &&
        trimmed.contains("location")
    ) {
      return listOf(
        IrAction.UnwrapRedirect(
          extractor = IrRedirectExtractor.NetworkLocation,
          allowedSchemes = ALLOWED_HTTP_SCHEMES,
        ),
      )
    }

    // Special multi-statement pattern B: Network body regex extraction (e.g. tb.cn)
    if (trimmed.contains("$.fetch(url)") && trimmed.contains(".exec(response.body)")) {
      val regexLiteral = extractFirstJsRegexLiteral(trimmed) ?: return null
      if (!isValidRegex(regexLiteral.pattern)) return null
      return listOf(
        IrAction.UnwrapRedirect(
          extractor = IrRedirectExtractor.NetworkBodyRegex(regexLiteral.pattern),
          allowedSchemes = ALLOWED_HTTP_SCHEMES,
        ),
      )
    }

    // General statement-by-statement parsing (handles combined setEncodedQuery + path.replace,
    // retainQueryParameters + removeQueryParameters, setHost, setEncodedPath, getQueryParameter)
    val actions = ArrayList<IrAction>()
    var remaining = trimmed

    // Handle multi-statement Amazon / Pinterest path replacement block:
    // const path = $.getEncodedPath(url);
    // const newPath = path.replace(/.../i, '...');
    // if (path !== newPath) { url = $.setEncodedPath(url, newPath); }
    val pathBlockMatch = PATH_REPLACE_BLOCK_REGEX.find(remaining)
    if (pathBlockMatch != null) {
      val jsRegex = parseJsRegexLiteral(pathBlockMatch.groupValues[1]) ?: return null
      val repl = parseJsStringLiteral(pathBlockMatch.groupValues[2]) ?: return null
      if (!isValidRegex(jsRegex.pattern)) return null
      actions +=
        IrAction.PathRewrite(
          pattern = jsRegex.pattern,
          replacement = repl,
          caseInsensitive = 'i' in jsRegex.flags,
        )
      remaining = remaining.removeRange(pathBlockMatch.range).trim()
    }

    val statements = splitJsStatements(remaining)
    for (stmt in statements) {
      val s = stmt.trim()
      if (s.isEmpty() || s == "return url") continue

      val expr =
        when {
          s.startsWith("return ") -> s.removePrefix("return ").trim()
          s.startsWith("url = ") -> s.removePrefix("url = ").trim()
          s.startsWith("url=") -> s.removePrefix("url=").trim()
          else -> return null
        }

      val parsed = parseSingleActionExpr(expr) ?: return null
      actions += parsed
    }

    return actions.takeIf { it.isNotEmpty() }
  }

  private fun parseSingleActionExpr(expr: String): List<IrAction>? {
    // 1. $.getQueryParameter(url, 'param')
    if (expr.startsWith("$.getQueryParameter(") && expr.endsWith(")")) {
      val args = splitJsCallArgs(expr.substring("$.getQueryParameter(".length, expr.length - 1))
      if (args.size != 2 || args[0].trim() != "url") return null
      val param = parseJsStringLiteral(args[1].trim()) ?: return null
      return listOf(
        IrAction.UnwrapRedirect(
          extractor = IrRedirectExtractor.QueryParam(param = param),
          allowedSchemes = ALLOWED_HTTP_SCHEMES,
        ),
      )
    }

    // 2. $.setEncodedQuery(url, null)
    if (expr.startsWith("$.setEncodedQuery(") && expr.endsWith(")")) {
      val args = splitJsCallArgs(expr.substring("$.setEncodedQuery(".length, expr.length - 1))
      if (args.size == 2 && args[0].trim() == "url" && args[1].trim() == "null") {
        return listOf(IrAction.RetainParams(target = IrParamTarget.QUERY))
      }
      return null
    }

    // 3. $.retainQueryParameters(url, 'pattern'[, null])
    if (expr.startsWith("$.retainQueryParameters(") && expr.endsWith(")")) {
      val args = splitJsCallArgs(expr.substring("$.retainQueryParameters(".length, expr.length - 1))
      if (args.size !in 2..3 || args[0].trim() != "url") return null
      if (args.size == 3 && args[2].trim() !in listOf("null", "undefined")) return null
      val keyPattern = parseJsStringLiteral(args[1].trim()) ?: return null
      if (!isValidRegex(keyPattern)) return null
      val action =
        if (LITERAL_ALTERNATION_REGEX.matches(keyPattern)) {
          IrAction.RetainParams(
            retainExactKeys = keyPattern.split('|').map { it.lowercase() }.toSet(),
            target = IrParamTarget.QUERY,
          )
        } else {
          IrAction.RetainParams(
            retainKeyRegex = keyPattern,
            target = IrParamTarget.QUERY,
          )
        }
      return listOf(action)
    }

    // 4. $.removeQueryParameters(url, 'keyPattern'[, 'valuePattern'])
    if (expr.startsWith("$.removeQueryParameters(") && expr.endsWith(")")) {
      val args = splitJsCallArgs(expr.substring("$.removeQueryParameters(".length, expr.length - 1))
      if (args.size !in 2..3 || args[0].trim() != "url") return null
      val keyPattern = parseJsStringLiteral(args[1].trim()) ?: return null
      val valuePattern = if (args.size == 3) parseNullableJsString(args[2])?.value else null
      if (!isValidRegex(keyPattern)) return null
      if (valuePattern != null && !isValidRegex(valuePattern)) return null

      return when {
        LITERAL_KEY_REGEX.matches(keyPattern) ->
          listOf(
            IrAction.StripParam(
              matcher = IrParamMatcher.Exact(keyPattern.lowercase()),
              valuePattern = valuePattern,
              target = IrParamTarget.QUERY,
            ),
          )
        LITERAL_ALTERNATION_REGEX.matches(keyPattern) ->
          keyPattern.split('|').map { literal ->
            IrAction.StripParam(
              matcher = IrParamMatcher.Exact(literal.lowercase()),
              valuePattern = valuePattern,
              target = IrParamTarget.QUERY,
            )
          }
        else ->
          listOf(
            IrAction.StripParam(
              matcher = IrParamMatcher.RegexParam(keyPattern, caseInsensitive = true),
              valuePattern = valuePattern,
              target = IrParamTarget.QUERY,
            ),
          )
      }
    }

    // 5. $.setHost(url, 'old.reddit.com')
    if (expr.startsWith("$.setHost(") && expr.endsWith(")")) {
      val args = splitJsCallArgs(expr.substring("$.setHost(".length, expr.length - 1))
      if (args.size != 2 || args[0].trim() != "url") return null
      val newHost = parseJsStringLiteral(args[1].trim()) ?: return null
      return listOf(IrAction.HostRewrite(newHost = newHost))
    }

    // 6. $.setEncodedPath(...)
    if (expr.startsWith("$.setEncodedPath(") && expr.endsWith(")")) {
      val args = splitJsCallArgs(expr.substring("$.setEncodedPath(".length, expr.length - 1))
      if (args.size != 2) return null
      val targetUrlExpr = args[0].trim()
      val newPathExpr = args[1].trim()

      // 6a. Inline path replace: $.setEncodedPath(url, $.getEncodedPath(url).replace(/.../i, ''))
      if (targetUrlExpr == "url") {
        val replaceMatch = INLINE_PATH_REPLACE_REGEX.matchEntire(newPathExpr)
        if (replaceMatch != null) {
          val jsRegex = parseJsRegexLiteral(replaceMatch.groupValues[1]) ?: return null
          val repl = parseJsStringLiteral(replaceMatch.groupValues[2]) ?: return null
          if (!isValidRegex(jsRegex.pattern)) return null
          return listOf(
            IrAction.PathRewrite(
              pattern = jsRegex.pattern,
              replacement = repl,
              caseInsensitive = 'i' in jsRegex.flags,
            ),
          )
        }
      }

      // 6b. Combined host rewrite + path prefix:
      // $.setEncodedPath($.setHost(url, 'old.reddit.com'), '/video' + $.getEncodedPath(url))
      if (targetUrlExpr.startsWith("$.setHost(") && targetUrlExpr.endsWith(")")) {
        val hostArgs =
          splitJsCallArgs(targetUrlExpr.substring("$.setHost(".length, targetUrlExpr.length - 1))
        if (hostArgs.size == 2 && hostArgs[0].trim() == "url") {
          val newHost = parseJsStringLiteral(hostArgs[1].trim()) ?: return null
          val prefixMatch = PATH_PREFIX_CONCAT_REGEX.matchEntire(newPathExpr)
          if (prefixMatch != null) {
            val prefix = parseJsStringLiteral(prefixMatch.groupValues[1]) ?: return null
            return listOf(IrAction.HostRewrite(newHost = newHost, pathPrefix = prefix))
          }
        }
      }
    }

    return null
  }

  // endregion

  // region Lightweight JS lexer helpers

  private data class NullableStr(val value: String?)

  private data class JsRegexLiteral(val pattern: String, val flags: String)

  private fun parseNullableJsString(token: String): NullableStr? {
    val trimmed = token.trim()
    if (trimmed == "null" || trimmed == "undefined") return NullableStr(null)
    val parsed = parseJsStringLiteral(trimmed) ?: return null
    return NullableStr(parsed)
  }

  private fun parseJsStringLiteral(token: String): String? {
    if (token.length < 2) return null
    val quote = token[0]
    if ((quote != '\'' && quote != '"') || token.last() != quote) return null
    val sb = StringBuilder(token.length - 2)
    var i = 1
    val end = token.length - 1
    while (i < end) {
      val c = token[i]
      if (c == '\\' && i + 1 < end) {
        when (val next = token[i + 1]) {
          '\\' -> sb.append('\\')
          '\'' -> sb.append('\'')
          '"' -> sb.append('"')
          'n' -> sb.append('\n')
          'r' -> sb.append('\r')
          't' -> sb.append('\t')
          else -> {
            sb.append('\\')
            sb.append(next)
          }
        }
        i += 2
      } else {
        sb.append(c)
        i++
      }
    }
    return sb.toString()
  }

  private fun parseJsRegexLiteral(token: String): JsRegexLiteral? {
    val trimmed = token.trim()
    if (!trimmed.startsWith("/")) return null
    var i = 1
    var inClass = false
    while (i < trimmed.length) {
      val c = trimmed[i]
      if (c == '\\' && i + 1 < trimmed.length) {
        i += 2
        continue
      }
      if (c == '[') inClass = true
      else if (c == ']') inClass = false
      else if (c == '/' && !inClass) {
        val rawPattern = trimmed.substring(1, i).replace("\\/", "/")
        val flags = trimmed.substring(i + 1)
        return JsRegexLiteral(rawPattern, flags)
      }
      i++
    }
    return null
  }

  private fun extractFirstJsRegexLiteral(script: String): JsRegexLiteral? {
    var i = 0
    while (i < script.length) {
      val c = script[i]
      if (c == '\'' || c == '"') {
        i = skipQuotedString(script, i, c)
        continue
      }
      if (c == '/') {
        val end = findRegexEnd(script, i)
        if (end > i) {
          var flagEnd = end + 1
          while (flagEnd < script.length && script[flagEnd].isLetter()) flagEnd++
          return parseJsRegexLiteral(script.substring(i, flagEnd))
        }
      }
      i++
    }
    return null
  }

  private fun findRegexEnd(text: String, startSlash: Int): Int {
    var i = startSlash + 1
    var inClass = false
    while (i < text.length) {
      val c = text[i]
      if (c == '\\' && i + 1 < text.length) {
        i += 2
        continue
      }
      if (c == '\n' || c == '\r') return -1
      if (c == '[') inClass = true
      else if (c == ']') inClass = false else if (c == '/' && !inClass) return i
      i++
    }
    return -1
  }

  private fun splitTopLevelOr(expr: String): List<String> {
    val parts = ArrayList<String>()
    var start = 0
    var depth = 0
    var i = 0
    while (i < expr.length) {
      val c = expr[i]
      when {
        c == '\'' || c == '"' -> {
          i = skipQuotedString(expr, i, c)
          continue
        }
        c == '(' || c == '[' || c == '{' -> depth++
        c == ')' || c == ']' || c == '}' -> if (depth > 0) depth--
        depth == 0 && expr.startsWith("||", i) -> {
          parts += expr.substring(start, i)
          start = i + 2
          i += 2
          continue
        }
      }
      i++
    }
    parts += expr.substring(start)
    return parts
  }

  private fun splitJsCallArgs(argsText: String): List<String> {
    val parts = ArrayList<String>()
    var start = 0
    var depth = 0
    var i = 0
    while (i < argsText.length) {
      val c = argsText[i]
      when {
        c == '\'' || c == '"' -> {
          i = skipQuotedString(argsText, i, c)
          continue
        }
        c == '/' && isRegexLiteralStart(argsText, i) -> {
          val end = findRegexEnd(argsText, i)
          if (end > i) {
            i = end + 1
            continue
          }
        }
        c == '(' || c == '[' || c == '{' -> depth++
        c == ')' || c == ']' || c == '}' -> if (depth > 0) depth--
        c == ',' && depth == 0 -> {
          parts += argsText.substring(start, i)
          start = i + 1
        }
      }
      i++
    }
    if (start <= argsText.length) {
      val tail = argsText.substring(start)
      if (tail.isNotBlank()) parts += tail
    }
    return parts
  }

  private fun splitJsStatements(text: String): List<String> {
    val parts = ArrayList<String>()
    var start = 0
    var depth = 0
    var i = 0
    while (i < text.length) {
      val c = text[i]
      when {
        c == '\'' || c == '"' -> {
          i = skipQuotedString(text, i, c)
          continue
        }
        c == '/' && isRegexLiteralStart(text, i) -> {
          val end = findRegexEnd(text, i)
          if (end > i) {
            i = end + 1
            continue
          }
        }
        c == '(' || c == '[' || c == '{' -> depth++
        c == ')' || c == ']' || c == '}' -> if (depth > 0) depth--
        c == ';' && depth == 0 -> {
          parts += text.substring(start, i)
          start = i + 1
        }
      }
      i++
    }
    if (start < text.length) parts += text.substring(start)
    return parts
  }

  private fun stripJsComments(text: String): String {
    val sb = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
      val c = text[i]
      when {
        c == '\'' || c == '"' -> {
          val next = skipQuotedString(text, i, c)
          sb.append(text, i, next)
          i = next
        }
        text.startsWith("//", i) -> {
          val nl = text.indexOf('\n', i + 2)
          i = if (nl < 0) text.length else nl
        }
        text.startsWith("/*", i) -> {
          val end = text.indexOf("*/", i + 2)
          i = if (end < 0) text.length else end + 2
        }
        c == '/' && isRegexLiteralStart(text, i) -> {
          val end = findRegexEnd(text, i)
          if (end > i) {
            sb.append(text, i, end + 1)
            i = end + 1
          } else {
            sb.append(c)
            i++
          }
        }
        else -> {
          sb.append(c)
          i++
        }
      }
    }
    return sb.toString()
  }

  private fun findMatchingDelimiter(text: String, openIdx: Int, open: Char, close: Char): Int {
    var depth = 0
    var i = openIdx
    while (i < text.length) {
      when {
        text.startsWith("\"\"\"", i) -> {
          val end = text.indexOf("\"\"\"", i + 3)
          i = if (end < 0) text.length else end + 3
          continue
        }
        text[i] == '"' || text[i] == '\'' -> {
          i = skipQuotedString(text, i, text[i])
          continue
        }
        text.startsWith("//", i) -> {
          val nl = text.indexOf('\n', i + 2)
          i = if (nl < 0) text.length else nl + 1
          continue
        }
        text.startsWith("/*", i) -> {
          val end = text.indexOf("*/", i + 2)
          i = if (end < 0) text.length else end + 2
          continue
        }
        text[i] == '/' && isRegexLiteralStart(text, i) -> {
          val end = findRegexEnd(text, i)
          if (end > i) {
            i = end + 1
            continue
          }
        }
        text[i] == open -> depth++
        text[i] == close -> {
          depth--
          if (depth == 0) return i
        }
      }
      i++
    }
    return -1
  }

  private fun isRegexLiteralStart(text: String, slashIdx: Int): Boolean {
    if (slashIdx + 1 >= text.length) return false
    val next = text[slashIdx + 1]
    if (next == '/' || next == '*') return false
    var prevIdx = slashIdx - 1
    while (prevIdx >= 0 && text[prevIdx].isWhitespace()) prevIdx--
    if (prevIdx < 0) return true
    return text[prevIdx] in "(,=:[!&|?{;}"
  }

  private fun skipQuotedString(text: String, start: Int, quote: Char): Int {
    var i = start + 1
    while (i < text.length) {
      val c = text[i]
      if (c == '\\') {
        i += 2
      } else if (c == quote) {
        return i + 1
      } else {
        i++
      }
    }
    return text.length
  }

  private fun isIdentChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_'

  private fun isValidRegex(pattern: String): Boolean = runCatching {
    Regex(pattern, RegexOption.IGNORE_CASE)
  }
    .isSuccess

  // endregion
}
