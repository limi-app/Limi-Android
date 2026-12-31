package personal.limi.ir.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val LIMI_IR_VERSION: Int = 1

val limiIrJson: Json = Json {
  ignoreUnknownKeys = true
  coerceInputValues = true
  encodeDefaults = false
  classDiscriminator = "kind"
}

/**
 * Stable bit-indexed identifier for every built-in and cloud rule source.
 *
 * Bits 0..7 are assigned to official sources; bits 8..31 remain available for future sources or
 * user-defined rule packs.
 */
@Serializable
enum class IrSource(val id: String, val bit: Int) {
  @SerialName("utm") UTM("utm", 0),
  @SerialName("utm_enhanced") UTM_ENHANCED("utm_enhanced", 1),
  @SerialName("firefox") FIREFOX("firefox", 2),
  @SerialName("brave_clean_urls") BRAVE_CLEAN_URLS("brave_clean_urls", 3),
  @SerialName("brave_debounce") BRAVE_DEBOUNCE("brave_debounce", 4),
  @SerialName("brave_query_filter") BRAVE_QUERY_FILTER("brave_query_filter", 5),
  @SerialName("clear_urls") CLEAR_URLS("clear_urls", 6),
  @SerialName("untracker") UNTRACKER("untracker", 7);

  val mask: Int
    get() = 1 shl bit

  companion object {
    fun fromId(id: String): IrSource? = entries.firstOrNull { it.id == id }
  }
}

/** Conflict resolution policy when one source wants to strip a parameter and another exempts it. */
@Serializable
enum class IrConflictPolicy {
  /** Strictly equivalent to running each enabled source independently. */
  @SerialName("per_source_exact") PER_SOURCE_EXACT,

  /** Conservative safety mode: if any enabled source exempts this URL, keep the parameter. */
  @SerialName("exemption_wins") EXEMPTION_WINS,
}

@Serializable
enum class IrParamTarget {
  @SerialName("query") QUERY,
  @SerialName("fragment") FRAGMENT,
  @SerialName("both") BOTH,
}

/** Declarative host matcher — expresses WHAT hosts match without leaking runtime indexing. */
@Serializable
sealed interface IrHostMatcher {
  @Serializable @SerialName("any") data object AnyHost : IrHostMatcher

  @Serializable @SerialName("exact") data class Exact(val host: String) : IrHostMatcher

  /** Matches [suffix] itself or any subdomain `*.<suffix>`. */
  @Serializable @SerialName("suffix") data class Suffix(val suffix: String) : IrHostMatcher

  /** Wildcard host glob (e.g. `*.amazon.*`, `www.google.*`). */
  @Serializable @SerialName("glob") data class Glob(val pattern: String) : IrHostMatcher

  /** Full-host case-insensitive regex (e.g. Untracker `$.matches` host pattern). */
  @Serializable @SerialName("regex") data class RegexHost(val pattern: String) : IrHostMatcher
}

/** Declarative URL scope matcher. */
@Serializable
sealed interface IrUrlMatcher {
  @Serializable @SerialName("any") data object AnyUrl : IrUrlMatcher

  @Serializable
  @SerialName("structured")
  data class Structured(
    val schemes: List<String> = emptyList(),
    val host: IrHostMatcher = IrHostMatcher.AnyHost,
    val pathQueryGlob: String? = null,
    val pathRegex: String? = null,
    val queryRegex: String? = null,
    val fragmentRegex: String? = null,
  ) : IrUrlMatcher

  /** Full-URL substring regex escape hatch (e.g. ClearURLs `urlPattern` / `exceptions`). */
  @Serializable
  @SerialName("regex")
  data class FullRegex(
    val pattern: String,
    val caseInsensitive: Boolean = true,
  ) : IrUrlMatcher
}

/** Declarative query/fragment parameter key selector. */
@Serializable
sealed interface IrParamMatcher {
  @Serializable @SerialName("exact") data class Exact(val name: String) : IrParamMatcher

  @Serializable @SerialName("prefix") data class Prefix(val value: String) : IrParamMatcher

  @Serializable
  @SerialName("regex")
  data class RegexParam(
    val pattern: String,
    val caseInsensitive: Boolean = true,
  ) : IrParamMatcher
}

/** Declarative redirect target extraction strategy. */
@Serializable
sealed interface IrRedirectExtractor {
  @Serializable
  @SerialName("query_param")
  data class QueryParam(
    val param: String,
    val base64Url: Boolean = false,
  ) : IrRedirectExtractor

  @Serializable
  @SerialName("path_regex")
  data class PathRegex(
    val pattern: String,
    val prependScheme: String = "https",
    val template: String? = null,
  ) : IrRedirectExtractor

  @Serializable
  @SerialName("url_regex_capture")
  data class UrlRegexCapture(
    val pattern: String,
    val recursivePercentDecode: Boolean = true,
  ) : IrRedirectExtractor

  /** Expands tracking short links by inspecting HTTP 3xx `Location` headers via platform I/O. */
  @Serializable @SerialName("network_location") data object NetworkLocation : IrRedirectExtractor

  /**
   * Expands tracking short links by extracting group 1 from the HTTP response body (e.g. tb.cn).
   */
  @Serializable
  @SerialName("network_body_regex")
  data class NetworkBodyRegex(val pattern: String) : IrRedirectExtractor
}

/** Declarative transformation action performed by a matched [IrRule]. */
@Serializable
sealed interface IrAction {
  @Serializable
  @SerialName("strip_param")
  data class StripParam(
    val matcher: IrParamMatcher,
    val valuePattern: String? = null,
    val target: IrParamTarget = IrParamTarget.QUERY,
  ) : IrAction

  /**
   * Whitelist query/fragment filter: retains only keys matching [retainExactKeys] or
   * [retainKeyRegex]. When both are empty/null, strips all parameters in [target].
   */
  @Serializable
  @SerialName("retain_params")
  data class RetainParams(
    val retainExactKeys: Set<String> = emptySet(),
    val retainKeyRegex: String? = null,
    val target: IrParamTarget = IrParamTarget.QUERY,
  ) : IrAction

  @Serializable
  @SerialName("unwrap_redirect")
  data class UnwrapRedirect(
    val extractor: IrRedirectExtractor,
    val allowedSchemes: Set<String> = setOf("http", "https"),
    val preserveOuterQuery: Boolean = false,
  ) : IrAction

  @Serializable
  @SerialName("raw_rewrite")
  data class RawRewrite(
    val pattern: String,
    val replacement: String = "",
    val caseInsensitive: Boolean = true,
  ) : IrAction

  @Serializable
  @SerialName("path_rewrite")
  data class PathRewrite(
    val pattern: String,
    val replacement: String = "",
    val caseInsensitive: Boolean = true,
  ) : IrAction

  @Serializable
  @SerialName("host_rewrite")
  data class HostRewrite(
    val newHost: String,
    val pathPrefix: String? = null,
  ) : IrAction
}

/** Provenance linking a deduplicated [IrRule] back to its originating source and optional group. */
@Serializable
data class IrRuleProvenance(
  val sourceBit: Int,
  val groupKey: String? = null,
  val defaultEnabled: Boolean = true,
) {
  val sourceMask: Int
    get() = 1 shl sourceBit
}

/** Metadata for a native rule group inside a source (e.g. ClearURLs provider or Untracker rule). */
@Serializable
data class IrRuleGroupInfo(
  val sourceId: String,
  val groupKey: String,
  val name: String,
  val description: String = "",
  val defaultEnabled: Boolean = true,
  val ruleCount: Int = 0,
  val supported: Boolean = true,
) {
  val fullKey: String
    get() = "$sourceId:$groupKey"
}

/** Source-wide exemption (e.g. Firefox `allowList`) decoupled from individual rules. */
@Serializable
data class IrSourceExemption(
  val scope: IrUrlMatcher,
  val sourceMask: Int,
)

/** Single declarative rule inside an [IrModule] or deduplicated [IrBundle]. */
@Serializable
data class IrRule(
  val id: String,
  val scope: IrUrlMatcher,
  val excludes: List<IrUrlMatcher> = emptyList(),
  val action: IrAction,
  val sourceMask: Int,
  val provenances: List<IrRuleProvenance>,
  val priority: Int = 0,
)

@Serializable
data class IrCompileDiagnostic(
  val sourceId: String,
  val groupKey: String? = null,
  val message: String,
)

/** Per-source declarative compilation unit produced on-device by each source adapter. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class IrModule(
  @EncodeDefault val irVersion: Int = LIMI_IR_VERSION,
  val source: IrSource,
  val upstreamVersion: String = "",
  val groups: List<IrRuleGroupInfo> = emptyList(),
  val rules: List<IrRule> = emptyList(),
  val sourceExemptions: List<IrSourceExemption> = emptyList(),
  val diagnostics: List<IrCompileDiagnostic> = emptyList(),
)

@Serializable
data class IrModuleMeta(
  val sourceId: String,
  val upstreamVersion: String = "",
  val rawRuleCount: Int = 0,
  val groupCount: Int = 0,
)

/**
 * Linked, canonicalized, deduplicated declarative IR bundle. Contains zero platform/runtime state
 * so runtimes across Android, HarmonyOS, iOS, or Desktop can index and execute it independently.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class IrBundle(
  @EncodeDefault val irVersion: Int = LIMI_IR_VERSION,
  val modules: Map<String, IrModuleMeta> = emptyMap(),
  val groupsBySource: Map<String, List<IrRuleGroupInfo>> = emptyMap(),
  val rules: List<IrRule> = emptyList(),
  val sourceExemptions: List<IrSourceExemption> = emptyList(),
  val diagnostics: List<IrCompileDiagnostic> = emptyList(),
)

/**
 * Overlay patch capturing user's granular per-group toggles without mutating synced upstream rules.
 *
 * Keys use `"<sourceId>:<groupKey>"` (e.g. `"clear_urls:amazon"`, `"untracker:7edf803f-..."`).
 */
@Serializable
data class RuleOverrides(
  val disabledGroups: Set<String> = emptySet(),
  val enabledDefaultOffGroups: Set<String> = emptySet(),
) {
  fun isGroupEnabled(sourceId: String, groupKey: String, defaultEnabled: Boolean): Boolean {
    val fullKey = "$sourceId:$groupKey"
    return if (defaultEnabled) fullKey !in disabledGroups else fullKey in enabledDefaultOffGroups
  }

  fun withGroupEnabled(
    sourceId: String,
    groupKey: String,
    defaultEnabled: Boolean,
    enabled: Boolean,
  ): RuleOverrides {
    val fullKey = "$sourceId:$groupKey"
    return if (defaultEnabled) {
      copy(
        disabledGroups = if (enabled) disabledGroups - fullKey else disabledGroups + fullKey,
        enabledDefaultOffGroups = enabledDefaultOffGroups - fullKey,
      )
    } else {
      copy(
        enabledDefaultOffGroups =
          if (enabled) enabledDefaultOffGroups + fullKey else enabledDefaultOffGroups - fullKey,
        disabledGroups = disabledGroups - fullKey,
      )
    }
  }

  fun resetSource(sourceId: String): RuleOverrides {
    val prefix = "$sourceId:"
    return copy(
      disabledGroups = disabledGroups.filterNot { it.startsWith(prefix) }.toSet(),
      enabledDefaultOffGroups = enabledDefaultOffGroups.filterNot { it.startsWith(prefix) }.toSet(),
    )
  }

  fun setAllGroupsForSource(groups: List<IrRuleGroupInfo>, enabled: Boolean): RuleOverrides {
    var updated = this
    for (group in groups) {
      if (!group.supported) continue
      updated =
        updated.withGroupEnabled(
          sourceId = group.sourceId,
          groupKey = group.groupKey,
          defaultEnabled = group.defaultEnabled,
          enabled = enabled,
        )
    }
    return updated
  }
}

@Serializable
data class IrAppliedRuleTrace(
  val stage: String,
  val ruleId: String,
  val sourceMask: Int,
  val detail: String,
)

@Serializable
data class IrCleanResult(
  val cleanedUrl: String,
  val changed: Boolean,
  val traces: List<IrAppliedRuleTrace> = emptyList(),
  val callbackErrors: List<String> = emptyList(),
)
