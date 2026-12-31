package personal.limi.logic.rules.common

import io.ktor.http.Parameters
import io.ktor.http.URLBuilder
import io.ktor.http.Url

fun processUTMParamsEnhanced(url: Url): Url {
  var changed = false
  val filteredParameters = Parameters.build {
    url.parameters.forEach { key, values ->
      if (key.startsWith("utm_", ignoreCase = true)) changed = true else appendAll(key, values)
    }
  }
  if (!changed) return url

  return URLBuilder(url)
    .apply {
      parameters.clear()
      parameters.appendAll(filteredParameters)
    }
    .build()
}
