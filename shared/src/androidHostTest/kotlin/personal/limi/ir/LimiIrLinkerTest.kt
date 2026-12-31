package personal.limi.ir

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import personal.limi.ir.adapters.BraveIrAdapter
import personal.limi.ir.adapters.BuiltinIrAdapter
import personal.limi.ir.adapters.ClearUrlsIrAdapter
import personal.limi.ir.adapters.FirefoxIrAdapter
import personal.limi.ir.linker.LimiIrLinker
import personal.limi.ir.model.IrAction
import personal.limi.ir.model.IrBundle
import personal.limi.ir.model.IrConflictPolicy
import personal.limi.ir.model.IrParamMatcher
import personal.limi.ir.model.IrSource
import personal.limi.ir.model.limiIrJson
import personal.limi.ir.runtime.LimiIrRuntime
import personal.limi.logic.rules.cloud.brave.BraveQueryRule
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsCatalog
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsProvider

class LimiIrLinkerTest {

  @Test
  fun deduplicatesIdenticalRulesAcrossSourcesAndCombinesBitmasks() {
    val firefox =
      FirefoxIrAdapter.compile(
        stripList = setOf("fbclid", "utm_source", "gclid"),
        allowList = emptySet(),
      )
    val braveClean =
      BraveIrAdapter.compileCleanUrls(
        listOf(
          BraveQueryRule(include = listOf("*://*/*"), params = listOf("fbclid", "utm_source")),
        ),
      )
    val braveFilter =
      BraveIrAdapter.compileQueryFilter(
        listOf(BraveQueryRule(include = listOf("*://*/*"), params = listOf("fbclid"))),
      )

    val bundle =
      LimiIrLinker.link(listOf(BuiltinIrAdapter.utmModule, firefox, braveClean, braveFilter))

    val utmSourceRules =
      bundle.rules.filter {
        val action = it.action as? IrAction.StripParam
        action?.matcher == IrParamMatcher.Exact("utm_source")
      }
    assertEquals(1, utmSourceRules.size)
    val expectedUtmMask =
      IrSource.UTM.mask or IrSource.FIREFOX.mask or IrSource.BRAVE_CLEAN_URLS.mask
    assertEquals(expectedUtmMask, utmSourceRules.single().sourceMask)
    assertEquals(3, utmSourceRules.single().provenances.size)

    val fbclidRules =
      bundle.rules.filter {
        val action = it.action as? IrAction.StripParam
        action?.matcher == IrParamMatcher.Exact("fbclid")
      }
    assertEquals(1, fbclidRules.size)
    val expectedFbMask =
      IrSource.FIREFOX.mask or IrSource.BRAVE_CLEAN_URLS.mask or IrSource.BRAVE_QUERY_FILTER.mask
    assertEquals(expectedFbMask, fbclidRules.single().sourceMask)
  }

  @Test
  fun keepsRulesWithDifferentExcludesOrTargetsSeparate() {
    val braveWithExclude =
      BraveIrAdapter.compileCleanUrls(
        listOf(
          BraveQueryRule(
            include = listOf("*://*/*"),
            exclude = listOf("*://allowed.example/*"),
            params = listOf("fbclid"),
          ),
        ),
      )
    val firefox = FirefoxIrAdapter.compile(stripList = setOf("fbclid"), allowList = emptySet())
    val clearUrls =
      ClearUrlsIrAdapter.compile(
        ClearUrlsCatalog(
          providers =
            mapOf("globalRules" to ClearUrlsProvider(urlPattern = ".*", rules = listOf("fbclid"))),
        ),
      )

    val bundle = LimiIrLinker.link(listOf(firefox, braveWithExclude, clearUrls))
    // 1) Firefox (AnyUrl, no excludes, QUERY)
    // 2) Brave (AnyUrl, excludes=[allowed.example], QUERY)
    // 3) ClearURLs (AnyUrl, no excludes, BOTH)
    assertEquals(3, bundle.rules.size)
  }

  @Test
  fun supportsBothPerSourceExactAndExemptionWinsConflictPolicies() {
    val firefox =
      FirefoxIrAdapter.compile(
        stripList = setOf("fbclid", "gclid"),
        allowList = setOf("googleadservices.com"),
      )
    val braveFilter =
      BraveIrAdapter.compileQueryFilter(
        listOf(BraveQueryRule(include = listOf("*://*/*"), params = listOf("fbclid"))),
      )

    val bundle = LimiIrLinker.link(listOf(firefox, braveFilter))
    val runtime = LimiIrRuntime(bundle)
    val activeMask = IrSource.FIREFOX.mask or IrSource.BRAVE_QUERY_FILTER.mask
    val input = "https://www.googleadservices.com/click?fbclid=1&gclid=2&keep=3"

    // PER_SOURCE_EXACT: Firefox is exempt on googleadservices.com (so gclid stays),
    // while Brave Query Filter is NOT exempt (so fbclid is stripped).
    val exactResult =
      runtime.cleanUrlSync(
        urlString = input,
        activeMask = activeMask,
        conflictPolicy = IrConflictPolicy.PER_SOURCE_EXACT,
      )
    assertEquals("https://www.googleadservices.com/click?gclid=2&keep=3", exactResult.cleanedUrl)

    // EXEMPTION_WINS: Any enabled source's exemption protects all parameters on this URL.
    val conservativeResult =
      runtime.cleanUrlSync(
        urlString = input,
        activeMask = activeMask,
        conflictPolicy = IrConflictPolicy.EXEMPTION_WINS,
      )
    assertEquals(input, conservativeResult.cleanedUrl)
  }

  @Test
  fun declarativeBundleRoundTripsThroughJsonLosslessly() {
    val bundle =
      LimiIrLinker.link(
        listOf(
          BuiltinIrAdapter.utmModule,
          BuiltinIrAdapter.utmEnhancedModule,
          FirefoxIrAdapter.compile(setOf("gclid", "fbclid"), setOf("docs.example.com"), 1700000L),
          ClearUrlsIrAdapter.compile(
            ClearUrlsCatalog(
              providers =
                mapOf(
                  "globalRules" to
                    ClearUrlsProvider(
                      urlPattern = ".*",
                      rules = listOf("yclid", "utm_.*"),
                      exceptions = listOf("^https?://exempt\\.example/"),
                    ),
                ),
            ),
          ),
        ),
      )

    val encoded = limiIrJson.encodeToString(bundle)
    val decoded = limiIrJson.decodeFromString<IrBundle>(encoded)
    assertEquals(bundle, decoded)
    assertTrue(encoded.contains("\"irVersion\""))
  }
}
