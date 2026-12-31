package personal.limi.platform

import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalDateTime

internal actual fun LocalDate.formatLocalizedMedium(): String {
  val formatter =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault())
  return toJavaLocalDate().format(formatter)
}

internal actual fun LocalDateTime.formatLocalizedMedium(): String {
  val formatter =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withLocale(Locale.getDefault())
  return toJavaLocalDateTime().format(formatter)
}
