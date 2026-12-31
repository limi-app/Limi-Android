package personal.limi.utils

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Url
import io.ktor.http.authority
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import personal.limi.ir.runtime.IrNetworkResolver
import personal.limi.logic.ensureUrlScheme
import personal.limi.logic.hasUrlScheme

private const val MAX_REDIRECTS = 10
private const val REDIRECT_CONNECT_TIMEOUT_MS = 8_000L
private const val REDIRECT_SOCKET_TIMEOUT_MS = 10_000L
private const val REDIRECT_REQUEST_TIMEOUT_MS = 12_000L
private const val MAX_BODY_BYTES = 512 * 1024L
private const val MAX_BODY_CHARS = 256 * 1024

/**
 * Ktor-backed [IrNetworkResolver] used by [personal.limi.ir.runtime.LimiIrRuntime] for short links.
 */
object KtorIrNetworkResolver : IrNetworkResolver {
  private val manualRedirectClient by lazy {
    HttpClient(CIO) {
      followRedirects = false
      expectSuccess = false
      install(HttpTimeout) {
        requestTimeoutMillis = REDIRECT_REQUEST_TIMEOUT_MS
        connectTimeoutMillis = REDIRECT_CONNECT_TIMEOUT_MS
        socketTimeoutMillis = REDIRECT_SOCKET_TIMEOUT_MS
      }
    }
  }

  private val bodyFetchClient by lazy {
    HttpClient(CIO) {
      followRedirects = true
      expectSuccess = false
      install(HttpTimeout) {
        requestTimeoutMillis = REDIRECT_REQUEST_TIMEOUT_MS
        connectTimeoutMillis = REDIRECT_CONNECT_TIMEOUT_MS
        socketTimeoutMillis = REDIRECT_SOCKET_TIMEOUT_MS
      }
    }
  }

  override suspend fun fetchRedirectLocation(url: String): String? {
    return try {
      val response = manualRedirectClient.get(url)
      if (response.status.value in 300..399) response.headers["Location"] else null
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    }
  }

  override suspend fun fetchBodyText(url: String): String? {
    return try {
      val response = bodyFetchClient.get(url)
      if (!response.status.isSuccess()) return null
      val length = response.contentLength()
      if (length != null && length > MAX_BODY_BYTES) return null
      response.bodyAsText().take(MAX_BODY_CHARS)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    }
  }
}

/** 获取重定向的 url */
suspend fun getRedirectsUrl(url: Url): Url {
  val client =
    HttpClient(CIO) {
      followRedirects = false
      install(HttpTimeout) {
        requestTimeoutMillis = REDIRECT_REQUEST_TIMEOUT_MS
        connectTimeoutMillis = REDIRECT_CONNECT_TIMEOUT_MS
        socketTimeoutMillis = REDIRECT_SOCKET_TIMEOUT_MS
      }
    }
  try {
    var current = url
    repeat(MAX_REDIRECTS) {
      val response = client.get(current)
      when {
        response.status.value in 300..399 -> {
          val redirectUrl = response.headers["Location"] ?: throw Exception("重定向缺少 Location 头")
          current = resolveRedirect(current, redirectUrl)
        }

        response.status.isSuccess() -> return current
        else -> throw Exception("未知的错误")
      }
    }
    throw Exception("重定向次数过多")
  } finally {
    client.close()
  }
}

internal fun resolveRedirect(current: Url, location: String): Url {
  val trimmed = location.trim()
  return when {
    trimmed.startsWith("//") -> Url("${current.protocol.name}:$trimmed")
    hasUrlScheme(trimmed) -> Url(trimmed)
    trimmed.startsWith("/") -> Url("${current.protocol.name}://${current.authority}$trimmed")
    trimmed.startsWith("?") ->
      Url("${current.protocol.name}://${current.authority}${current.encodedPath}$trimmed")
    trimmed.startsWith("#") -> {
      val query = if (current.encodedQuery.isEmpty()) "" else "?${current.encodedQuery}"
      Url("${current.protocol.name}://${current.authority}${current.encodedPath}$query$trimmed")
    }
    trimmed.substringBefore('?').substringBefore('#').contains('/') ->
      resolveRelativePath(current, trimmed)
    else -> Url(ensureUrlScheme(trimmed))
  }
}

/** 将不带协议、不以 / 开头的相对路径 Location 基于当前 URL 的路径目录解析 */
private fun resolveRelativePath(current: Url, location: String): Url {
  val basePath = current.encodedPath
  val dir =
    if (basePath.endsWith('/')) {
      basePath
    } else {
      basePath.substringBeforeLast('/', "") + "/"
    }
  return Url("${current.protocol.name}://${current.authority}$dir$location")
}
