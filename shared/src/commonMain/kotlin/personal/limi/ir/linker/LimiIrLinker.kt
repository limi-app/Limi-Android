package personal.limi.ir.linker

import personal.limi.ir.model.IrAction
import personal.limi.ir.model.IrBundle
import personal.limi.ir.model.IrCompileDiagnostic
import personal.limi.ir.model.IrHostMatcher
import personal.limi.ir.model.IrModule
import personal.limi.ir.model.IrModuleMeta
import personal.limi.ir.model.IrParamMatcher
import personal.limi.ir.model.IrRule
import personal.limi.ir.model.IrRuleGroupInfo
import personal.limi.ir.model.IrRuleProvenance
import personal.limi.ir.model.IrSourceExemption
import personal.limi.ir.model.IrUrlMatcher
import personal.limi.ir.model.LIMI_IR_VERSION

/**
 * Pure Mid-End linker merging per-source declarative [IrModule]s into a canonical, deduplicated
 * [IrBundle].
 *
 * Rules with identical normalized `(scope, excludes, action)` collapse into a single [IrRule] with
 * combined [IrRule.sourceMask] and full [IrRule.provenances], preserving exact per-source and
 * per-group semantics without runtime overhead.
 */
object LimiIrLinker {

  fun link(modules: List<IrModule>): IrBundle {
    val moduleMeta = LinkedHashMap<String, IrModuleMeta>(modules.size)
    val groupsBySource = LinkedHashMap<String, List<IrRuleGroupInfo>>()
    val diagnostics = mutableListOf<IrCompileDiagnostic>()

    val mergedRules = LinkedHashMap<RuleDedupKey, MutableRuleAccumulator>()
    val mergedExemptions = LinkedHashMap<IrUrlMatcher, Int>()

    for (module in modules) {
      val sourceId = module.source.id
      moduleMeta[sourceId] =
        IrModuleMeta(
          sourceId = sourceId,
          upstreamVersion = module.upstreamVersion,
          rawRuleCount = module.rules.size,
          groupCount = module.groups.size,
        )
      if (module.groups.isNotEmpty()) {
        groupsBySource[sourceId] = module.groups
      }
      diagnostics += module.diagnostics

      for (exemption in module.sourceExemptions) {
        val canonicalScope = canonicalizeUrlMatcher(exemption.scope)
        val existingMask = mergedExemptions[canonicalScope] ?: 0
        mergedExemptions[canonicalScope] = existingMask or exemption.sourceMask
      }

      for (rule in module.rules) {
        val canonicalScope = canonicalizeUrlMatcher(rule.scope)
        val canonicalExcludes =
          rule.excludes
            .map(::canonicalizeUrlMatcher)
            .distinctBy { it.toString() }
            .sortedBy {
              it.toString()
            }
        val canonicalAction = canonicalizeAction(rule.action)
        val dedupKey = RuleDedupKey(canonicalScope, canonicalExcludes, canonicalAction)

        val acc =
          mergedRules.getOrPut(dedupKey) {
            MutableRuleAccumulator(
              id = rule.id,
              scope = canonicalScope,
              excludes = canonicalExcludes,
              action = canonicalAction,
              priority = rule.priority,
            )
          }
        acc.sourceMask = acc.sourceMask or rule.sourceMask
        acc.priority = maxOf(acc.priority, rule.priority)
        for (prov in rule.provenances) {
          acc.provenances += prov
        }
      }
    }

    val finalRules =
      mergedRules.values.map { acc ->
        IrRule(
          id = acc.id,
          scope = acc.scope,
          excludes = acc.excludes,
          action = acc.action,
          sourceMask = acc.sourceMask,
          provenances = acc.provenances.toList(),
          priority = acc.priority,
        )
      }

    val finalExemptions =
      mergedExemptions.entries.map { (scope, mask) ->
        IrSourceExemption(scope = scope, sourceMask = mask)
      }

    return IrBundle(
      irVersion = LIMI_IR_VERSION,
      modules = moduleMeta,
      groupsBySource = groupsBySource,
      rules = finalRules,
      sourceExemptions = finalExemptions,
      diagnostics = diagnostics,
    )
  }

  private data class RuleDedupKey(
    val scope: IrUrlMatcher,
    val excludes: List<IrUrlMatcher>,
    val action: IrAction,
  )

  private class MutableRuleAccumulator(
    val id: String,
    val scope: IrUrlMatcher,
    val excludes: List<IrUrlMatcher>,
    val action: IrAction,
    var priority: Int,
  ) {
    var sourceMask: Int = 0
    val provenances: LinkedHashSet<IrRuleProvenance> = LinkedHashSet()
  }

  private fun canonicalizeUrlMatcher(matcher: IrUrlMatcher): IrUrlMatcher =
    when (matcher) {
      IrUrlMatcher.AnyUrl -> IrUrlMatcher.AnyUrl
      is IrUrlMatcher.Structured -> {
        val schemes =
          matcher.schemes
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() && it != "*" }
            .distinct()
            .sorted()
        val host = canonicalizeHostMatcher(matcher.host)
        val pathQueryGlob =
          matcher.pathQueryGlob?.takeIf { it.isNotEmpty() && it != "/*" && it != "*" }
        if (
          schemes.isEmpty() &&
            host == IrHostMatcher.AnyHost &&
            pathQueryGlob == null &&
            matcher.pathRegex == null &&
            matcher.queryRegex == null &&
            matcher.fragmentRegex == null
        ) {
          IrUrlMatcher.AnyUrl
        } else {
          matcher.copy(schemes = schemes, host = host, pathQueryGlob = pathQueryGlob)
        }
      }
      is IrUrlMatcher.FullRegex -> {
        val normalized = normalizePortableRegex(matcher.pattern)
        if (normalized == ".*" || normalized == "^.*$") {
          IrUrlMatcher.AnyUrl
        } else {
          matcher.copy(pattern = normalized)
        }
      }
    }

  private fun canonicalizeHostMatcher(host: IrHostMatcher): IrHostMatcher =
    when (host) {
      IrHostMatcher.AnyHost -> IrHostMatcher.AnyHost
      is IrHostMatcher.Exact -> IrHostMatcher.Exact(host.host.trim().lowercase())
      is IrHostMatcher.Suffix ->
        IrHostMatcher.Suffix(host.suffix.trim().lowercase().removePrefix("."))
      is IrHostMatcher.Glob -> {
        val norm = host.pattern.trim().lowercase()
        when {
          norm == "*" -> IrHostMatcher.AnyHost
          '*' !in norm -> IrHostMatcher.Exact(norm)
          norm.startsWith("*.") && '*' !in norm.substring(2) ->
            IrHostMatcher.Suffix(norm.substring(2))
          else -> IrHostMatcher.Glob(norm)
        }
      }
      is IrHostMatcher.RegexHost -> IrHostMatcher.RegexHost(normalizePortableRegex(host.pattern))
    }

  private fun canonicalizeAction(action: IrAction): IrAction =
    when (action) {
      is IrAction.StripParam ->
        action.copy(
          matcher =
            when (val m = action.matcher) {
              is IrParamMatcher.Exact -> IrParamMatcher.Exact(m.name.trim().lowercase())
              is IrParamMatcher.Prefix -> IrParamMatcher.Prefix(m.value.trim().lowercase())
              is IrParamMatcher.RegexParam ->
                IrParamMatcher.RegexParam(
                  pattern = normalizePortableRegex(m.pattern),
                  caseInsensitive = m.caseInsensitive,
                )
            },
          valuePattern = action.valuePattern?.takeIf { it.isNotEmpty() },
        )
      is IrAction.RetainParams ->
        action.copy(
          retainExactKeys =
            action.retainExactKeys.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet(),
          retainKeyRegex = action.retainKeyRegex?.let(::normalizePortableRegex),
        )
      is IrAction.RawRewrite -> action.copy(pattern = normalizePortableRegex(action.pattern))
      is IrAction.PathRewrite -> action.copy(pattern = normalizePortableRegex(action.pattern))
      is IrAction.HostRewrite -> action.copy(newHost = action.newHost.trim().lowercase())
      is IrAction.UnwrapRedirect -> action
    }

  /** Normalizes JS-escaped `\/` to portable `/` outside character classes when safe. */
  internal fun normalizePortableRegex(pattern: String): String = pattern.replace("\\/", "/")
}
