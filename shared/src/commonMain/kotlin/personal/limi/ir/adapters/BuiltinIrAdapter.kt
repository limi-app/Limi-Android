package personal.limi.ir.adapters

import personal.limi.ir.model.IrAction
import personal.limi.ir.model.IrModule
import personal.limi.ir.model.IrParamMatcher
import personal.limi.ir.model.IrParamTarget
import personal.limi.ir.model.IrRule
import personal.limi.ir.model.IrRuleProvenance
import personal.limi.ir.model.IrSource
import personal.limi.ir.model.IrUrlMatcher

/** Compiles Limi's built-in UTM and UTM Enhanced rules into declarative [IrModule]s. */
object BuiltinIrAdapter {
  private val UTM_PARAMS =
    listOf("utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content")

  val utmModule: IrModule by lazy {
    val provenance = listOf(IrRuleProvenance(sourceBit = IrSource.UTM.bit))
    IrModule(
      source = IrSource.UTM,
      upstreamVersion = "builtin",
      rules =
        UTM_PARAMS.map { key ->
          IrRule(
            id = "utm:$key",
            scope = IrUrlMatcher.AnyUrl,
            action =
              IrAction.StripParam(
                matcher = IrParamMatcher.Exact(key),
                target = IrParamTarget.QUERY,
              ),
            sourceMask = IrSource.UTM.mask,
            provenances = provenance,
          )
        },
    )
  }

  val utmEnhancedModule: IrModule by lazy {
    val provenance = listOf(IrRuleProvenance(sourceBit = IrSource.UTM_ENHANCED.bit))
    IrModule(
      source = IrSource.UTM_ENHANCED,
      upstreamVersion = "builtin",
      rules =
        listOf(
          IrRule(
            id = "utm_enhanced:utm_",
            scope = IrUrlMatcher.AnyUrl,
            action =
              IrAction.StripParam(
                matcher = IrParamMatcher.Prefix("utm_"),
                target = IrParamTarget.QUERY,
              ),
            sourceMask = IrSource.UTM_ENHANCED.mask,
            provenances = provenance,
          ),
        ),
    )
  }
}
