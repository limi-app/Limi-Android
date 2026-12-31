package personal.limi.ir

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import personal.limi.ir.adapters.BraveIrAdapter
import personal.limi.ir.adapters.BuiltinIrAdapter
import personal.limi.ir.adapters.ClearUrlsIrAdapter
import personal.limi.ir.adapters.FirefoxIrAdapter
import personal.limi.ir.linker.LimiIrLinker
import personal.limi.ir.model.IrSource
import personal.limi.ir.runtime.LimiIrRuntime
import personal.limi.logic.rules.cloud.brave.BraveQueryRule
import personal.limi.logic.rules.cloud.brave.DebounceRule
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsCatalog
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsProvider

class LimiIrAdaptersTest {

  @Test
  fun compilesAndExecutesAllFiveCloudSourcesAndBuiltins() {
    val firefox =
      FirefoxIrAdapter.compile(
        stripList = setOf("gclid", "fbclid", "mkt_tok"),
        allowList = setOf("googleadservices.com"),
      )
    val braveCleanUrls =
      BraveIrAdapter.compileCleanUrls(
        listOf(
          BraveQueryRule(
            include = listOf("*://*.amazon.*/*"),
            exclude = listOf("*://smile.amazon.com/*"),
            params = listOf("tag", "ref"),
          ),
        ),
      )
    val braveQueryFilter =
      BraveIrAdapter.compileQueryFilter(
        listOf(BraveQueryRule(include = listOf("*://*/*"), params = listOf("mc_eid"))),
      )
    val braveDebounce =
      BraveIrAdapter.compileDebounce(
        listOf(
          DebounceRule(
            include = listOf("*://go.skimresources.com/*"),
            action = "redirect",
            param = "url",
          ),
          DebounceRule(
            include = listOf("*://b64.example/*"),
            action = "base64,redirect",
            param = "u",
          ),
          DebounceRule(
            include = listOf("*://amp.example/*"),
            action = "regex-path",
            param = "^/c/s/(.+)$",
            prepend_scheme = "https",
          ),
          DebounceRule(
            include = listOf("*://tpl.example/*"),
            action = "regex-path-template",
            param = "^/r/([^/]+)/(.+)$",
            redirect_url_template = "https://$1/$2",
          ),
        ),
      )
    val clearUrls =
      ClearUrlsIrAdapter.compile(
        ClearUrlsCatalog(
          providers =
            mapOf(
              "globalRules" to
                ClearUrlsProvider(
                  urlPattern = ".*",
                  rules = listOf("yclid", "utm_[a-z_]+"),
                  referralMarketing = listOf("aff_id"),
                ),
              "amazon" to
                ClearUrlsProvider(
                  urlPattern = "^https?://(?:www\\.)?amazon\\.com",
                  rawRules = listOf("/ref=[^/?#]*"),
                  exceptions = listOf("^https?://www\\.amazon\\.com/gp/keep"),
                ),
              "out" to
                ClearUrlsProvider(
                  urlPattern = "^https?://out\\.example/",
                  redirections = listOf("^https?://out\\.example/\\?to=([^&]+)"),
                ),
              "blockedComplete" to
                ClearUrlsProvider(
                  urlPattern = "^https?://blocked\\.example/",
                  completeProvider = true,
                  rules = listOf("keep"),
                ),
            ),
        ),
      )

    val bundle =
      LimiIrLinker.link(
        listOf(
          BuiltinIrAdapter.utmModule,
          BuiltinIrAdapter.utmEnhancedModule,
          firefox,
          braveCleanUrls,
          braveQueryFilter,
          braveDebounce,
          clearUrls,
        ),
      )
    val runtime = LimiIrRuntime(bundle)
    val allMask =
      IrSource.UTM.mask or
        IrSource.UTM_ENHANCED.mask or
        IrSource.FIREFOX.mask or
        IrSource.BRAVE_CLEAN_URLS.mask or
        IrSource.BRAVE_QUERY_FILTER.mask or
        IrSource.BRAVE_DEBOUNCE.mask or
        IrSource.CLEAR_URLS.mask

    // Multi-hop: Brave Debounce -> ClearURLs redirect -> rawRule + query & fragment stripping
    val chained =
      "https://go.skimresources.com/?url=https%3A%2F%2Fout.example%2F%3Fto%3Dhttps%253A%252F%252Fwww.amazon.com%252Fdp%252FB001%252Fref%253Dsr_1%253Ftag%253Daff%2526yclid%253D9%2526mc_eid%253D8%2526keep%253D1%2523yclid%253D7%2526section%253D2"
    val cleanedChain = runtime.cleanUrlSync(chained, allMask)
    assertEquals("https://www.amazon.com/dp/B001?keep=1#section=2", cleanedChain.cleanedUrl)
    assertTrue(cleanedChain.changed)

    // Base64 redirect
    val b64 = "https://b64.example/go?u=aHR0cHM6Ly9leGFtcGxlLmNvbS9wP3V0bV9zb3VyY2U9eCZrPTE"
    assertEquals("https://example.com/p?k=1", runtime.cleanUrlSync(b64, allMask).cleanedUrl)

    // regex-path preserving outer query
    val amp = "https://amp.example/c/s/news.example/story?gclid=1&id=42"
    assertEquals("https://news.example/story?id=42", runtime.cleanUrlSync(amp, allMask).cleanedUrl)

    // regex-path-template
    val tpl = "https://tpl.example/r/shop.example/item/7?fbclid=9&page=2"
    assertEquals(
      "https://shop.example/item/7?page=2",
      runtime.cleanUrlSync(tpl, allMask).cleanedUrl,
    )

    // Brave exclude honored
    val smile = "https://smile.amazon.com/dp/B001?tag=charity&keep=1"
    assertEquals(
      "https://smile.amazon.com/dp/B001?tag=charity&keep=1",
      runtime.cleanUrlSync(smile, IrSource.BRAVE_CLEAN_URLS.mask).cleanedUrl,
    )

    // ClearURLs exception honored
    val keepAmazon = "https://www.amazon.com/gp/keep/ref=nav_1?keep=1"
    assertEquals(
      keepAmazon,
      runtime.cleanUrlSync(keepAmazon, IrSource.CLEAR_URLS.mask).cleanedUrl,
    )

    // ClearURLs completeProvider skipped
    val blocked = "https://blocked.example/?keep=1"
    assertFalse(runtime.cleanUrlSync(blocked, IrSource.CLEAR_URLS.mask).changed)
    assertTrue(clearUrls.groups.none { it.groupKey == "blockedComplete" })

    // Unsafe javascript: redirect rejected
    val unsafe = "https://go.skimresources.com/?url=javascript%3Aalert(1)"
    assertEquals(unsafe, runtime.cleanUrlSync(unsafe, IrSource.BRAVE_DEBOUNCE.mask).cleanedUrl)

    // Scheme-less style preserved
    val schemeless = "example.com/page?utm_source=x&utm_custom=y&id=5"
    assertEquals(
      "example.com/page?id=5",
      runtime.cleanUrlSync(schemeless, IrSource.UTM_ENHANCED.mask).cleanedUrl,
    )
  }

  @Test
  fun engineCachesRuntimeAndInvalidatesOnlyWhenInputsChange() {
    val inputs1 = IrSourceInputs(firefoxStripList = setOf("gclid"))
    val inputs2 = IrSourceInputs(firefoxStripList = setOf("gclid"))
    val inputs3 = IrSourceInputs(firefoxStripList = setOf("gclid", "fbclid"))

    val r1 = LimiIrEngine.getRuntime(inputs1)
    val r2 = LimiIrEngine.getRuntime(inputs2)
    val r3 = LimiIrEngine.getRuntime(inputs3)

    assertTrue("identical inputs reuse cached runtime", r1 === r2)
    assertTrue("changed inputs rebuild runtime", r1 !== r3)
  }
}
