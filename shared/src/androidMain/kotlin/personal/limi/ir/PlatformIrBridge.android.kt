package personal.limi.ir

import io.ktor.http.Url
import java.lang.ref.PhantomReference
import java.lang.ref.ReferenceQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import personal.limi.ir.runtime.IrNetworkResolver

actual object PlatformIrBridge {
  private val revisionSeq = AtomicLong(0L)
  private val refQueue = ReferenceQueue<Any>()
  private val trackedRefs = ConcurrentHashMap.newKeySet<OwnedHandleRef>()
  private val reaperStarted = AtomicBoolean(false)

  private class OwnedHandleRef(
    referent: Any,
    val handle: Long,
  ) : PhantomReference<Any>(referent, refQueue)

  private fun ensureReaperStarted() {
    if (!reaperStarted.compareAndSet(false, true)) return
    val thread =
      Thread(
        {
          while (true) {
            val ref =
              try {
                refQueue.remove() as? OwnedHandleRef
              } catch (_: InterruptedException) {
                continue
              }
            if (ref != null) {
              trackedRefs.remove(ref)
              LimiIrNativeBridge.nativeDestroyEngine(ref.handle)
            }
          }
        },
        "limi-ir-handle-reaper",
      )
    thread.isDaemon = true
    thread.start()
  }

  actual fun version(): Int = LimiIrNativeBridge.nativeVersion()

  actual fun nextRevision(): Long = revisionSeq.incrementAndGet()

  actual fun createEngine(): Long {
    val handle = LimiIrNativeBridge.nativeCreateEngine()
    check(handle > 0L) { "Failed to allocate native LimiIrEngine handle" }
    return handle
  }

  actual fun createEngineFromBundle(bundleJson: String): Long {
    val handle = LimiIrNativeBridge.nativeCreateEngineFromBundle(bundleJson)
    check(handle > 0L) { "Failed to allocate native LimiIrEngine from bundle JSON" }
    return handle
  }

  actual fun destroyEngine(handle: Long) {
    if (handle > 0L) {
      LimiIrNativeBridge.nativeDestroyEngine(handle)
    }
  }

  actual fun trackOwnedHandle(owner: Any, handle: Long) {
    if (handle <= 0L) return
    ensureReaperStarted()
    trackedRefs.add(OwnedHandleRef(owner, handle))
  }

  actual fun updateSources(handle: Long, inputsJson: String): Boolean =
    LimiIrNativeBridge.nativeUpdateSources(handle, inputsJson)

  actual fun cleanUrlSync(
    handle: Long,
    url: String,
    activeMask: Int,
    overridesJson: String,
    conflictPolicyCode: Int,
    collectTrace: Boolean,
  ): String =
    LimiIrNativeBridge.nativeCleanUrlSync(
      handle,
      url,
      activeMask,
      overridesJson,
      conflictPolicyCode,
      collectTrace,
    ) ?: error("Native LimiIrEngine returned null for cleanUrlSync (handle=$handle)")

  actual fun cleanUrlWithNetwork(
    handle: Long,
    url: String,
    activeMask: Int,
    overridesJson: String,
    conflictPolicyCode: Int,
    collectTrace: Boolean,
    networkResolver: IrNetworkResolver?,
  ): String {
    val callback =
      if (networkResolver == null) {
        null
      } else {
        object : LimiIrNativeNetworkCallback {
          override fun fetchRedirectLocation(url: String): String? {
            val parsed = runCatching { Url(url) }.getOrNull() ?: return null
            return runBlocking { networkResolver.fetchRedirectLocation(parsed) }
          }

          override fun fetchBodyText(url: String): String? {
            val parsed = runCatching { Url(url) }.getOrNull() ?: return null
            return runBlocking { networkResolver.fetchBodyText(parsed) }
          }
        }
      }

    return LimiIrNativeBridge.nativeCleanUrlWithNetwork(
      handle,
      url,
      activeMask,
      overridesJson,
      conflictPolicyCode,
      collectTrace,
      callback,
    ) ?: error("Native LimiIrEngine returned null for cleanUrlWithNetwork (handle=$handle)")
  }

  actual fun listGroups(handle: Long, sourceId: String): String =
    LimiIrNativeBridge.nativeListGroups(handle, sourceId)
      ?: error("Native LimiIrEngine returned null for listGroups (handle=$handle)")

  actual fun exportBundle(handle: Long): String =
    LimiIrNativeBridge.nativeExportBundle(handle)
      ?: error("Native LimiIrEngine returned null for exportBundle (handle=$handle)")

  actual fun compileSource(sourceId: String, rawPayload: String): String =
    LimiIrNativeBridge.nativeCompileSource(sourceId, rawPayload)
      ?: error("Native LimiIrEngine returned null for compileSource (sourceId=$sourceId)")

  actual fun linkModules(modulesJson: String): String =
    LimiIrNativeBridge.nativeLinkModules(modulesJson)
      ?: error("Native LimiIrEngine returned null for linkModules")
}
