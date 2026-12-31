package personal.limi.ir

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import personal.limi.data.rules.RuleConfig
import personal.limi.ir.model.IrAction
import personal.limi.ir.model.IrHostMatcher
import personal.limi.ir.model.IrParamMatcher
import personal.limi.ir.model.IrParamTarget
import personal.limi.ir.model.IrRule
import personal.limi.ir.model.IrRuleProvenance
import personal.limi.ir.model.IrSource
import personal.limi.ir.model.IrUrlMatcher
import personal.limi.ir.model.RuleOverrides
import personal.limi.ir.runtime.LimiIrRuntime
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsCatalog
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsProvider

/**
 * Redundant edge-case, host-index soundness, corruption-resilience, and multi-parameter stress
 * tests for Limi IR.
 */
class LimiIrEdgeCaseAndStressTest {

  @Test
  fun activeMaskFromConfigMapsEverySingleSourceFlagUniquely() {
    val empty =
      RuleConfig(
        UTMParams = false,
        UTMParamsEnhanced = false,
        firefoxQueryStripping = false,
        braveCleanUrls = false,
        braveDebounce = false,
        braveQueryFilter = false,
        clearUrls = false,
        untracker = false,
      )
    assertEquals(0, LimiIrEngine.activeMaskFromConfig(empty))
    assertEquals(IrSource.UTM.mask, LimiIrEngine.activeMaskFromConfig(empty.copy(UTMParams = true)))
    assertEquals(
      IrSource.UTM_ENHANCED.mask,
      LimiIrEngine.activeMaskFromConfig(empty.copy(UTMParamsEnhanced = true)),
    )
    assertEquals(
      IrSource.FIREFOX.mask,
      LimiIrEngine.activeMaskFromConfig(empty.copy(firefoxQueryStripping = true)),
    )
    assertEquals(
      IrSource.BRAVE_CLEAN_URLS.mask,
      LimiIrEngine.activeMaskFromConfig(empty.copy(braveCleanUrls = true)),
    )
    assertEquals(
      IrSource.BRAVE_DEBOUNCE.mask,
      LimiIrEngine.activeMaskFromConfig(empty.copy(braveDebounce = true)),
    )
    assertEquals(
      IrSource.BRAVE_QUERY_FILTER.mask,
      LimiIrEngine.activeMaskFromConfig(empty.copy(braveQueryFilter = true)),
    )
    assertEquals(
      IrSource.CLEAR_URLS.mask,
      LimiIrEngine.activeMaskFromConfig(empty.copy(clearUrls = true)),
    )
    assertEquals(
      IrSource.UNTRACKER.mask,
      LimiIrEngine.activeMaskFromConfig(empty.copy(untracker = true)),
    )

    val allOn =
      RuleConfig(
        UTMParams = true,
        UTMParamsEnhanced = true,
        firefoxQueryStripping = true,
        braveCleanUrls = true,
        braveDebounce = true,
        braveQueryFilter = true,
        clearUrls = true,
        untracker = true,
      )
    val expectedAll = IrSource.entries.fold(0) { acc, src -> acc or src.mask }
    assertEquals(expectedAll, LimiIrEngine.activeMaskFromConfig(allOn))
  }

  @Test
  fun handlesCorruptedPersistedPayloadsAndOverridesWithoutCrashing() {
    assertEquals(RuleOverrides(), LimiIrEngine.decodeRuleOverrides(""))
    assertEquals(RuleOverrides(), LimiIrEngine.decodeRuleOverrides("   "))
    assertEquals(RuleOverrides(), LimiIrEngine.decodeRuleOverrides("{not valid json"))
    assertEquals(
      RuleOverrides(disabledGroups = setOf("clear_urls:amazon")),
      LimiIrEngine.decodeRuleOverrides(
        """{"disabledGroups":["clear_urls:amazon"],"futureField":123}""",
      ),
    )

    assertTrue(LimiIrEngine.clearUrlsGroups("{broken json").isEmpty())
    assertTrue(LimiIrEngine.untrackerGroups("<html>502 Bad Gateway</html>").isEmpty())

    val corruptedInputs =
      IrSourceInputs(
        braveCleanUrlsRaw = "not json",
        braveDebounceRaw = "{bad}",
        braveQueryFilterRaw = "[123]",
        clearUrlsRaw = "broken",
        untrackerRaw = "not kotlin rules",
      )
    val runtime = LimiIrEngine.getRuntime(corruptedInputs)
    // Built-in UTM still works cleanly even when every cloud payload is corrupted
    val cleaned =
      runtime.cleanUrlSync(
        "https://example.com/page?utm_source=test&keep=1",
        IrSource.UTM.mask or IrSource.CLEAR_URLS.mask or IrSource.UNTRACKER.mask,
      )
    assertEquals("https://example.com/page?keep=1", cleaned.cleanedUrl)
  }

  @Test
  fun handlesMalformedUrlsValuelessParamsMultiValuesAndUnicodeSafely() {
    val untracker =
      LimiIrEngine.compileSource(IrSource.UNTRACKER, UntrackerTestFixture.loadRealBuiltinRuleList())
    val clearUrls =
      compileClearUrlsViaRust(
        ClearUrlsCatalog(
          providers =
            mapOf(
              "globalRules" to
                ClearUrlsProvider(urlPattern = ".*", rules = listOf("fbclid", "yclid")),
            ),
        ),
      )
    val runtime =
      LimiIrRuntime(
        LimiIrEngine.linkModules(
          listOf(LimiIrEngine.compileSource(IrSource.UTM), clearUrls, untracker),
        ),
      )
    val allMask = IrSource.UTM.mask or IrSource.CLEAR_URLS.mask or IrSource.UNTRACKER.mask

    // Blank / malformed / non-http inputs never throw
    assertEquals("", runtime.cleanUrlSync("", allMask).cleanedUrl)
    assertEquals("   ", runtime.cleanUrlSync("   ", allMask).cleanedUrl)
    assertFalse(runtime.cleanUrlSync("https://example.com/?utm_source=1", 0).changed)

    // Scheme-less host:port preserved cleanly without adding scheme
    assertEquals(
      "intranet:8080/api?keep=1",
      runtime.cleanUrlSync("intranet:8080/api?utm_source=nav&keep=1", allMask).cleanedUrl,
    )

    // Multi-valued Bilibili parameter: p=1 stripped while p=2 is preserved!
    assertEquals(
      "https://www.bilibili.com/video/BV1xx?p=2&t=15",
      runtime
        .cleanUrlSync("https://www.bilibili.com/video/BV1xx?p=1&p=2&t=15&spm_id_from=333", allMask)
        .cleanedUrl,
    )

    // Valueless query parameter preserved when non-tracking
    val valueless = runtime.cleanUrlSync("https://example.com/view?flag&utm_source=share", allMask)
    assertTrue(
      "valueless param 'flag' must survive: ${valueless.cleanedUrl}",
      "flag" in valueless.cleanedUrl,
    )
    assertFalse(
      "utm_source must be removed: ${valueless.cleanedUrl}",
      "utm_source" in valueless.cleanedUrl,
    )

    // Unicode / percent-encoded query parameter preserved intact (Google Search Untracker)
    assertEquals(
      "https://www.google.com/search?q=%E4%B8%AD%E6%96%87%E6%B5%8B%E8%AF%95",
      runtime
        .cleanUrlSync(
          "https://www.google.com/search?q=%E4%B8%AD%E6%96%87%E6%B5%8B%E8%AF%95&ei=abc&oq=test",
          IrSource.UNTRACKER.mask,
        )
        .cleanedUrl,
    )

    // Fragment anchor without '=' preserved while tracking fragment param is stripped
    assertEquals(
      "https://example.com/doc#heading-2",
      runtime
        .cleanUrlSync("https://example.com/doc#fbclid=1&heading-2&yclid=2", allMask)
        .cleanedUrl,
    )
    assertEquals(
      "https://example.com/doc",
      runtime.cleanUrlSync("https://example.com/doc#fbclid=1&yclid=2", allMask).cleanedUrl,
    )
  }

  @Test
  fun hostIndexExtractorNeverProducesFalseNegativesOnAdversarialRegexes() {
    val prov = listOf(IrRuleProvenance(sourceBit = IrSource.CLEAR_URLS.bit))
    val adversarialRules =
      listOf(
        // 1. Optional prefix WITHOUT dot before stem: foobar.com MUST match (must not stem-index
        // "bar")
        IrRule(
          id = "adv:opt-prefix-no-dot",
          scope = IrUrlMatcher.FullRegex("""^https?://(?:foo)?bar\.com"""),
          action = IrAction.StripParam(IrParamMatcher.Exact("t1"), target = IrParamTarget.QUERY),
          sourceMask = IrSource.CLEAR_URLS.mask,
          provenances = prov,
        ),
        // 2. Unanchored regex matching query-embedded URL on another host
        IrRule(
          id = "adv:unanchored",
          scope = IrUrlMatcher.FullRegex("""https?://target\.example"""),
          action = IrAction.StripParam(IrParamMatcher.Exact("t2"), target = IrParamTarget.QUERY),
          sourceMask = IrSource.CLEAR_URLS.mask,
          provenances = prov,
        ),
        // 3. Top-level alternation across unrelated domains
        IrRule(
          id = "adv:top-alt",
          scope = IrUrlMatcher.FullRegex("""^https?://alpha\.example|^https?://beta\.example"""),
          action = IrAction.StripParam(IrParamMatcher.Exact("t3"), target = IrParamTarget.QUERY),
          sourceMask = IrSource.CLEAR_URLS.mask,
          provenances = prov,
        ),
        // 4. Optional alternation where one branch lacks trailing dot
        IrRule(
          id = "adv:mixed-opt-alt",
          scope = IrUrlMatcher.FullRegex("""^https?://(?:pre|www\.)?shop\.example"""),
          action = IrAction.StripParam(IrParamMatcher.Exact("t4"), target = IrParamTarget.QUERY),
          sourceMask = IrSource.CLEAR_URLS.mask,
          provenances = prov,
        ),
        // 5. Unescaped dot in RegexHost (like Untracker's 'search.app')
        IrRule(
          id = "adv:unescaped-dot-host",
          scope = IrUrlMatcher.Structured(host = IrHostMatcher.RegexHost("search.app")),
          action = IrAction.StripParam(IrParamMatcher.Exact("t5"), target = IrParamTarget.QUERY),
          sourceMask = IrSource.CLEAR_URLS.mask,
          provenances = prov,
        ),
        // 6. Character class inside domain label (like ClearURLs mercadoli[bv]re)
        IrRule(
          id = "adv:char-class-domain",
          scope = IrUrlMatcher.FullRegex("""^https?://(?:[a-z0-9-]+\.)*?mercadoli[bv]re\.com"""),
          action = IrAction.StripParam(IrParamMatcher.Exact("t6"), target = IrParamTarget.QUERY),
          sourceMask = IrSource.CLEAR_URLS.mask,
          provenances = prov,
        ),
      )

    val runtime =
      LimiIrRuntime(
        LimiIrEngine.linkModules(
          listOf(
            personal.limi.ir.model.IrModule(
              source = IrSource.CLEAR_URLS,
              rules = adversarialRules,
            ),
          ),
        ),
      )
    val mask = IrSource.CLEAR_URLS.mask

    assertEquals(
      "https://foobar.com/?keep=1",
      runtime.cleanUrlSync("https://foobar.com/?t1=1&keep=1", mask).cleanedUrl,
    )
    assertEquals(
      "https://bar.com/?keep=1",
      runtime.cleanUrlSync("https://bar.com/?t1=1&keep=1", mask).cleanedUrl,
    )
    assertEquals(
      "https://other.org/?next=https://target.example&keep=1",
      runtime
        .cleanUrlSync("https://other.org/?next=https://target.example&t2=1&keep=1", mask)
        .cleanedUrl,
    )
    assertEquals(
      "https://beta.example/?keep=1",
      runtime.cleanUrlSync("https://beta.example/?t3=1&keep=1", mask).cleanedUrl,
    )
    assertEquals(
      "https://preshop.example/?keep=1",
      runtime.cleanUrlSync("https://preshop.example/?t4=1&keep=1", mask).cleanedUrl,
    )
    assertEquals(
      "https://searchxapp/?keep=1",
      runtime.cleanUrlSync("https://searchXapp/?t5=1&keep=1", mask).cleanedUrl,
    )
    assertEquals(
      "https://www.mercadolivre.com/item?keep=1",
      runtime.cleanUrlSync("https://www.mercadolivre.com/item?t6=1&keep=1", mask).cleanedUrl,
    )
  }

  @Test
  fun firefoxExemptionRespectsExactAndSubdomainMatchWithoutOverMatchingLookalikes() {
    val firefox =
      compileFirefoxModuleViaRust(
        stripList = setOf("gclid"),
        allowList = setOf("googleadservices.com"),
      )
    val runtime = LimiIrRuntime(LimiIrEngine.linkModules(listOf(firefox)))
    val mask = IrSource.FIREFOX.mask

    // Apex and subdomain are exempt
    assertEquals(
      "https://googleadservices.com/click?gclid=1",
      runtime.cleanUrlSync("https://googleadservices.com/click?gclid=1", mask).cleanedUrl,
    )
    assertEquals(
      "https://pagead2.googleadservices.com/click?gclid=1",
      runtime.cleanUrlSync("https://pagead2.googleadservices.com/click?gclid=1", mask).cleanedUrl,
    )
    // Lookalike suffix (not dot-delimited) MUST NOT be exempt
    assertEquals(
      "https://evilgoogleadservices.com/click",
      runtime.cleanUrlSync("https://evilgoogleadservices.com/click?gclid=1", mask).cleanedUrl,
    )
  }

  @Test
  fun braveUrlPatternMatcherHandlesSchemesWildcardsAndInvalidPatternsGracefully() {
    val validMod =
      compileBraveCleanUrlsViaRust(
        listOf(
          personal.limi.logic.rules.cloud.brave.BraveQueryRule(
            include = listOf("https://*.amazon.*/*"),
            params = listOf("ref"),
          ),
        ),
      )
    assertTrue(validMod.rules.single().scope is IrUrlMatcher.Structured)

    val anyMod =
      compileBraveCleanUrlsViaRust(
        listOf(
          personal.limi.logic.rules.cloud.brave.BraveQueryRule(
            include = listOf("*://*/*"),
            params = listOf("ref"),
          ),
        ),
      )
    assertEquals(IrUrlMatcher.AnyUrl, anyMod.rules.single().scope)

    val invalidMod =
      compileBraveCleanUrlsViaRust(
        listOf(
          personal.limi.logic.rules.cloud.brave.BraveQueryRule(
            include = listOf("not-a-pattern", "https:///missing-host", "://missing-scheme"),
            params = listOf("ref"),
          ),
        ),
      )
    assertTrue(invalidMod.rules.isEmpty())

    // Verify scheme restriction is enforced in runtime
    val httpOnlyRule =
      compileBraveCleanUrlsViaRust(
        listOf(
          personal.limi.logic.rules.cloud.brave.BraveQueryRule(
            include = listOf("https://shop.example/*"),
            params = listOf("ref"),
          ),
        ),
      )
    val runtime = LimiIrRuntime(LimiIrEngine.linkModules(listOf(httpOnlyRule)))
    val mask = IrSource.BRAVE_CLEAN_URLS.mask
    assertEquals(
      "https://shop.example/item",
      runtime.cleanUrlSync("https://shop.example/item?ref=1", mask).cleanedUrl,
    )
    assertEquals(
      "http://shop.example/item?ref=1",
      runtime.cleanUrlSync("http://shop.example/item?ref=1", mask).cleanedUrl,
    )
  }
}
