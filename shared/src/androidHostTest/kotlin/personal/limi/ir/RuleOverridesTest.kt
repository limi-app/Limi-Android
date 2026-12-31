package personal.limi.ir

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import personal.limi.ir.adapters.ClearUrlsIrAdapter
import personal.limi.ir.adapters.FirefoxIrAdapter
import personal.limi.ir.adapters.UntrackerIrAdapter
import personal.limi.ir.linker.LimiIrLinker
import personal.limi.ir.model.IrSource
import personal.limi.ir.model.RuleOverrides
import personal.limi.ir.runtime.LimiIrRuntime
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsCatalog
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsProvider

class RuleOverridesTest {

  @Test
  fun disablingClearUrlsProviderRespectsGroupGranularityWithoutBreakingOtherSources() {
    val firefox = FirefoxIrAdapter.compile(stripList = setOf("fbclid"), allowList = emptySet())
    val clearUrls =
      ClearUrlsIrAdapter.compile(
        ClearUrlsCatalog(
          providers =
            mapOf(
              "globalRules" to
                ClearUrlsProvider(urlPattern = ".*", rules = listOf("fbclid", "yclid")),
              "amazon" to
                ClearUrlsProvider(
                  urlPattern = "^https?://(?:www\\.)?amazon\\.com",
                  rules = listOf("tag"),
                ),
            ),
        ),
      )

    val bundle = LimiIrLinker.link(listOf(firefox, clearUrls))
    val runtime = LimiIrRuntime(bundle)
    val bothMask = IrSource.FIREFOX.mask or IrSource.CLEAR_URLS.mask
    val url = "https://www.amazon.com/dp/B001?fbclid=1&yclid=2&tag=3&keep=4"

    // Default: all groups enabled
    assertEquals(
      "https://www.amazon.com/dp/B001?keep=4",
      runtime.cleanUrlSync(url, bothMask).cleanedUrl,
    )

    // Disable only ClearURLs `amazon` group: tag stays, yclid & fbclid still stripped
    val disableAmazon =
      RuleOverrides()
        .withGroupEnabled(IrSource.CLEAR_URLS.id, "amazon", defaultEnabled = true, enabled = false)
    assertEquals(
      "https://www.amazon.com/dp/B001?tag=3&keep=4",
      runtime.cleanUrlSync(url, bothMask, overrides = disableAmazon).cleanedUrl,
    )

    // Disable ClearURLs `globalRules`: yclid stays, but fbclid is STILL stripped by Firefox!
    val disableGlobal =
      RuleOverrides()
        .withGroupEnabled(
          IrSource.CLEAR_URLS.id,
          "globalRules",
          defaultEnabled = true,
          enabled = false,
        )
    assertEquals(
      "https://www.amazon.com/dp/B001?yclid=2&keep=4",
      runtime.cleanUrlSync(url, bothMask, overrides = disableGlobal).cleanedUrl,
    )

    // With only ClearURLs active and `globalRules` disabled, both fbclid & yclid stay
    assertEquals(
      "https://www.amazon.com/dp/B001?fbclid=1&yclid=2&keep=4",
      runtime.cleanUrlSync(url, IrSource.CLEAR_URLS.mask, overrides = disableGlobal).cleanedUrl,
    )
  }

  @Test
  fun untrackerGroupOverridesAndBatchOperationsWorkIndependently() {
    val source = UntrackerTestFixture.loadRealBuiltinRuleList()
    val module = UntrackerIrAdapter.compile(source)
    val runtime = LimiIrRuntime(LimiIrLinker.link(listOf(module)))
    val mask = IrSource.UNTRACKER.mask

    val bilibiliGroup = module.groups.first { it.name == "Bilibili" }
    val oldRedditGroup = module.groups.first { it.name == "Old Reddit" }

    // Disable Bilibili group only
    val withoutBili =
      RuleOverrides()
        .withGroupEnabled(
          sourceId = bilibiliGroup.sourceId,
          groupKey = bilibiliGroup.groupKey,
          defaultEnabled = bilibiliGroup.defaultEnabled,
          enabled = false,
        )
    assertEquals(
      "https://www.bilibili.com/video/BV1xx?spm_id_from=333&t=30",
      runtime
        .cleanUrlSync(
          "https://www.bilibili.com/video/BV1xx?spm_id_from=333&t=30",
          mask,
          withoutBili,
        )
        .cleanedUrl,
    )
    // YouTube still works when only Bilibili is disabled
    assertEquals(
      "https://youtu.be/abc?t=10",
      runtime.cleanUrlSync("https://youtu.be/abc?si=track&t=10", mask, withoutBili).cleanedUrl,
    )

    // Disable all supported groups -> Untracker becomes a no-op
    val allOff = RuleOverrides().setAllGroupsForSource(module.groups, enabled = false)
    assertEquals(
      "https://youtu.be/abc?si=track&t=10",
      runtime.cleanUrlSync("https://youtu.be/abc?si=track&t=10", mask, allOff).cleanedUrl,
    )

    // Resetting untracker leaves clear_urls overrides untouched
    val mixed =
      allOff
        .withGroupEnabled(IrSource.CLEAR_URLS.id, "amazon", defaultEnabled = true, enabled = false)
        .withGroupEnabled(
          oldRedditGroup.sourceId,
          oldRedditGroup.groupKey,
          defaultEnabled = false,
          enabled = true,
        )
    val afterReset = mixed.resetSource(IrSource.UNTRACKER.id)
    assertFalse(afterReset.isGroupEnabled(IrSource.CLEAR_URLS.id, "amazon", defaultEnabled = true))
    assertTrue(
      afterReset.isGroupEnabled(
        bilibiliGroup.sourceId,
        bilibiliGroup.groupKey,
        defaultEnabled = true,
      ),
    )
    assertFalse(
      afterReset.isGroupEnabled(
        oldRedditGroup.sourceId,
        oldRedditGroup.groupKey,
        defaultEnabled = false,
      ),
    )

    // Persistence round-trip
    val encoded = LimiIrEngine.encodeRuleOverrides(mixed)
    assertEquals(mixed, LimiIrEngine.decodeRuleOverrides(encoded))
  }
}
