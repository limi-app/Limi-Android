package personal.limi.data.rules

data class RuleConfig(
  val UTMParams: Boolean,
  val UTMParamsEnhanced: Boolean,
  val firefoxQueryStripping: Boolean,
  val braveCleanUrls: Boolean,
  val braveDebounce: Boolean,
  val braveQueryFilter: Boolean,
  val clearUrls: Boolean,
  val untracker: Boolean = false,
)
