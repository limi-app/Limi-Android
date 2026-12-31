package personal.limi.ir

import personal.limi.ir.runtime.IrNetworkResolver

/**
 * Multiplatform native bridge into the cross-platform Rust `Limi-IR` library (`liblimi_ir_jni` on
 * Android/JVM; N-API / Cangjie FFI on HarmonyOS).
 *
 * Kept strictly free of `java.*` / `android.*` types so `commonMain` stays 100% portable.
 */
expect object PlatformIrBridge {
  fun version(): Int

  fun nextRevision(): Long

  fun createEngine(): Long

  fun createEngineFromBundle(bundleJson: String): Long

  fun destroyEngine(handle: Long)

  /**
   * Registers an ad-hoc owned native handle for GC cleanup if a caller omits [AutoCloseable.close].
   */
  fun trackOwnedHandle(owner: Any, handle: Long)

  fun updateSources(handle: Long, inputsJson: String): Boolean

  fun cleanUrlSync(
    handle: Long,
    url: String,
    activeMask: Int,
    overridesJson: String,
    conflictPolicyCode: Int,
    collectTrace: Boolean,
  ): String

  fun cleanUrlWithNetwork(
    handle: Long,
    url: String,
    activeMask: Int,
    overridesJson: String,
    conflictPolicyCode: Int,
    collectTrace: Boolean,
    networkResolver: IrNetworkResolver?,
  ): String

  fun listGroups(handle: Long, sourceId: String): String

  fun exportBundle(handle: Long): String

  fun compileSource(sourceId: String, rawPayload: String): String

  fun linkModules(modulesJson: String): String
}
