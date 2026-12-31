package personal.limi.platform

import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime

/**
 * Shared parsing via `kotlinx-datetime`, delegating locale-aware rendering to platform formatters.
 */
object PlatformDateTimeFormatter {
  fun formatDate(isoDate: String): String = runCatching {
    LocalDate.parse(isoDate).formatLocalizedMedium()
  }
    .getOrDefault(isoDate)

  fun formatDateTime(isoDateTime: String): String = runCatching {
    LocalDateTime.parse(isoDateTime.replace(" ", "T")).formatLocalizedMedium()
  }
    .getOrDefault(isoDateTime)

  fun formatEpochMillis(epochMillis: Long, fallback: String = "-"): String = runCatching {
    Instant.fromEpochMilliseconds(epochMillis)
      .toLocalDateTime(TimeZoneContext.System.currentTimeZone())
      .formatLocalizedMedium()
  }
    .getOrDefault(fallback)
}

internal expect fun LocalDate.formatLocalizedMedium(): String

internal expect fun LocalDateTime.formatLocalizedMedium(): String
