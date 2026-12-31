package personal.limi.platform

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

internal actual val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

internal actual fun <T> platformRunBlocking(block: suspend () -> T): T = runBlocking { block() }
