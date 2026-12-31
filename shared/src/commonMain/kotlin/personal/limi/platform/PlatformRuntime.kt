package personal.limi.platform

import kotlinx.coroutines.CoroutineDispatcher

/** Platform I/O dispatcher for blocking disk/network operations. */
internal expect val ioDispatcher: CoroutineDispatcher

/** Platform blocking bridge for synchronous preference accessors. */
internal expect fun <T> platformRunBlocking(block: suspend () -> T): T
