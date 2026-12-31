package personal.limi.ir.adapters

import personal.limi.ir.model.IrAction
import personal.limi.ir.model.IrHostMatcher
import personal.limi.ir.model.IrModule
import personal.limi.ir.model.IrParamMatcher
import personal.limi.ir.model.IrParamTarget
import personal.limi.ir.model.IrRule
import personal.limi.ir.model.IrRuleProvenance
import personal.limi.ir.model.IrSource
import personal.limi.ir.model.IrSourceExemption
import personal.limi.ir.model.IrUrlMatcher
import personal.limi.logic.rules.cloud.firefox.QueryStrippingData

/** Compiles Firefox Remote Settings Query Stripping lists into a declarative [IrModule]. */
object FirefoxIrAdapter {

  fun compile(data: QueryStrippingData): IrModule =
    compile(
      stripList = data.stripList,
      allowList = data.allowList,
      lastModified = data.lastModified,
    )

  fun compile(
    stripList: Set<String>,
    allowList: Set<String>,
    lastModified: Long = 0L,
  ): IrModule {
    val source = IrSource.FIREFOX
    val provenance = listOf(IrRuleProvenance(sourceBit = source.bit))

    val normalizedStrip =
      stripList.mapNotNull { it.trim().lowercase().takeIf { key -> key.isNotEmpty() } }.distinct()
    val rules = normalizedStrip.map { param ->
      IrRule(
        id = "firefox:$param",
        scope = IrUrlMatcher.AnyUrl,
        action =
          IrAction.StripParam(
            matcher = IrParamMatcher.Exact(param),
            target = IrParamTarget.QUERY,
          ),
        sourceMask = source.mask,
        provenances = provenance,
      )
    }

    val exemptions =
      allowList
        .mapNotNull { it.trim().lowercase().removePrefix(".").takeIf { host -> host.isNotEmpty() } }
        .distinct()
        .map { allowedHost ->
          IrSourceExemption(
            scope = IrUrlMatcher.Structured(host = IrHostMatcher.Suffix(allowedHost)),
            sourceMask = source.mask,
          )
        }

    return IrModule(
      source = source,
      upstreamVersion = if (lastModified > 0L) lastModified.toString() else "",
      rules = rules,
      sourceExemptions = exemptions,
    )
  }
}
