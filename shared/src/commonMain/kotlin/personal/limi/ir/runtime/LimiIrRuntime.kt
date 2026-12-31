package personal.limi.ir.runtime

import io.ktor.http.Url
import kotlin.concurrent.Volatile
import kotlinx.coroutines.withContext
import personal.limi.ir.PlatformIrBridge
import personal.limi.ir.model.IrBundle
import personal.limi.ir.model.IrCleanResult
import personal.limi.ir.model.IrConflictPolicy
import personal.limi.ir.model.RuleOverrides
import personal.limi.ir.model.limiIrJson
import personal.limi.platform.ioDispatcher

/** Optional platform I/O hook for network-backed redirect expansion (`b23.tv`, `tb.cn`, etc.). */
interface IrNetworkResolver {
  /** Performs a single non-redirecting HTTP request and returns the `Location` header if 3xx. */
  suspend fun fetchRedirectLocation(url: Url): String?

  /** Fetches the HTTP response body text (used by `NetworkBodyRegex`, e.g. `tb.cn`). */
  suspend fun fetchBodyText(url: Url): String?
}

/**
 * Thin KMP runtime façade backed by the cross-platform Rust `Limi-IR` indexed engine via
 * [PlatformIrBridge].
 *
 * When constructed from a custom [IrBundle], this instance owns its native engine handle and
 * supports deterministic release via [close] (with automatic GC fallback cleanup). Instances
 * returned by [personal.limi.ir.LimiIrEngine.getRuntime] share the singleton incremental engine.
 */
class LimiIrRuntime
internal constructor(
  private val handle: Long,
  private val ownsHandle: Boolean,
  private val initialBundle: IrBundle? = null,
) : AutoCloseable {

  @Volatile private var closed = false

  constructor(
    bundle: IrBundle,
  ) : this(
    handle = PlatformIrBridge.createEngineFromBundle(limiIrJson.encodeToString(bundle)),
    ownsHandle = true,
    initialBundle = bundle,
  ) {
    PlatformIrBridge.trackOwnedHandle(this, handle)
  }

  val bundle: IrBundle by lazy {
    initialBundle ?: limiIrJson.decodeFromString<IrBundle>(PlatformIrBridge.exportBundle(handle))
  }

  /**
   * Synchronous cleaning path applying all local rules (local redirects, rewrites, query/fragment
   * filtering) inside the Rust indexed runtime.
   */
  fun cleanUrlSync(
    urlString: String,
    activeMask: Int,
    overrides: RuleOverrides = RuleOverrides(),
    conflictPolicy: IrConflictPolicy = IrConflictPolicy.PER_SOURCE_EXACT,
    collectTrace: Boolean = false,
  ): IrCleanResult {
    if (urlString.isBlank() || activeMask == 0) {
      return IrCleanResult(cleanedUrl = urlString, changed = false)
    }
    val overridesJson = serializeOverrides(overrides)
    val rawResult =
      PlatformIrBridge.cleanUrlSync(
        handle = handle,
        url = urlString,
        activeMask = activeMask,
        overridesJson = overridesJson,
        conflictPolicyCode = policyCode(conflictPolicy),
        collectTrace = collectTrace,
      )
    return limiIrJson.decodeFromString(rawResult)
  }

  /**
   * Full cleaning path supporting both local rules and optional network-backed short-link expansion
   * (`b23.tv`, `tb.cn`, `xhslink.com`, etc.) via [networkResolver].
   */
  suspend fun cleanUrl(
    urlString: String,
    activeMask: Int,
    overrides: RuleOverrides = RuleOverrides(),
    conflictPolicy: IrConflictPolicy = IrConflictPolicy.PER_SOURCE_EXACT,
    networkResolver: IrNetworkResolver? = null,
    collectTrace: Boolean = false,
  ): IrCleanResult {
    if (urlString.isBlank() || activeMask == 0) {
      return IrCleanResult(cleanedUrl = urlString, changed = false)
    }
    if (networkResolver == null) {
      return cleanUrlSync(urlString, activeMask, overrides, conflictPolicy, collectTrace)
    }
    val overridesJson = serializeOverrides(overrides)
    val rawResult =
      withContext(ioDispatcher) {
        PlatformIrBridge.cleanUrlWithNetwork(
          handle = handle,
          url = urlString,
          activeMask = activeMask,
          overridesJson = overridesJson,
          conflictPolicyCode = policyCode(conflictPolicy),
          collectTrace = collectTrace,
          networkResolver = networkResolver,
        )
      }
    return limiIrJson.decodeFromString(rawResult)
  }

  override fun close() {
    if (!ownsHandle || closed) return
    closed = true
    PlatformIrBridge.destroyEngine(handle)
  }

  private fun serializeOverrides(overrides: RuleOverrides): String =
    if (overrides.disabledGroups.isEmpty() && overrides.enabledDefaultOffGroups.isEmpty()) {
      ""
    } else {
      limiIrJson.encodeToString(overrides)
    }

  private fun policyCode(policy: IrConflictPolicy): Int =
    when (policy) {
      IrConflictPolicy.PER_SOURCE_EXACT -> 0
      IrConflictPolicy.EXEMPTION_WINS -> 1
    }
}
