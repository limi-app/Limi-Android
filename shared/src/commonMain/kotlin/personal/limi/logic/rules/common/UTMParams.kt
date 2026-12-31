package personal.limi.logic.rules.common

import io.ktor.http.Parameters
import io.ktor.http.URLBuilder
import io.ktor.http.Url

private val UTM_PARAMS =
  setOf("utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content")

fun processUTMParams(url: Url): Url {
  var changed = false
  val filteredParameters = Parameters.build {
    url.parameters.forEach { key, values ->
      if (key.lowercase() in UTM_PARAMS) changed = true else appendAll(key, values)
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
