package personal.limi.ir

import io.ktor.http.Url
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import personal.limi.ir.adapters.UntrackerIrAdapter
import personal.limi.ir.linker.LimiIrLinker
import personal.limi.ir.model.IrSource
import personal.limi.ir.model.RuleOverrides
import personal.limi.ir.runtime.IrNetworkResolver
import personal.limi.ir.runtime.LimiIrRuntime

class UntrackerIrAdapterTest {

  private fun loadRealUntrackerSource(): String = UntrackerTestFixture.loadRealBuiltinRuleList()

  private fun buildRealUntrackerRuntime(): Pair<LimiIrRuntime, personal.limi.ir.model.IrModule> {
    val module = UntrackerIrAdapter.compile(loadRealUntrackerSource(), upstreamVersion = "fixture")
    val bundle = LimiIrLinker.link(listOf(module))
    return LimiIrRuntime(bundle) to module
  }

  @Test
  fun compilesAllDeclarativeRulesFromRealUntrackerBuiltinRuleList() {
    val (_, module) = buildRealUntrackerRuntime()

    assertEquals(30, module.groups.size)
    val supported = module.groups.filter { it.supported }
    val unsupported = module.groups.filterNot { it.supported }

    // 29 of 30 upstream rules transpile cleanly into declarative Limi IR; only Bilibili BV uses
    // custom BigInt JS math and is gracefully flagged as unsupported.
    assertEquals(29, supported.size)
    assertEquals(listOf("Bilibili BV"), unsupported.map { it.name })
    assertEquals(1, module.diagnostics.size)

    val oldReddit = module.groups.firstOrNull { it.name == "Old Reddit" }
    assertNotNull(oldReddit)
    assertFalse("Old Reddit must stay disabled by default", oldReddit!!.defaultEnabled)
    assertTrue("Old Reddit must be supported", oldReddit.supported)

    val bilibili = module.groups.firstOrNull { it.name == "Bilibili" }
    assertNotNull(bilibili)
    assertTrue(bilibili!!.defaultEnabled)
    assertTrue(bilibili.supported)
  }

  @Test
  fun bilibiliRulesReplaceStandaloneImplementationFaithfully() {
    val (runtime, _) = buildRealUntrackerRuntime()
    val mask = IrSource.UNTRACKER.mask

    // Drops tracking params + p=1, keeps t=30
    assertEquals(
      "https://www.bilibili.com/video/BV1xx411c7mD?t=30",
      runtime
        .cleanUrlSync(
          "https://www.bilibili.com/video/BV1xx411c7mD?spm_id_from=333.1007&vd_source=abc&p=1&t=30",
          mask,
        )
        .cleanedUrl,
    )

    // Preserves all 7 whitelisted params including p=2 (not p=1)
    assertEquals(
      "https://m.bilibili.com/video/BV1xx411c7mD?p=2&t=45&start_progress=1200&business_id=9&business_type=1&itemsId=7&lottery_id=8",
      runtime
        .cleanUrlSync(
          "https://m.bilibili.com/video/BV1xx411c7mD?p=2&t=45&start_progress=1200&business_id=9&business_type=1&itemsId=7&lottery_id=8&vd_source=x&share_source=copy_web",
          mask,
        )
        .cleanedUrl,
    )

    // Works across subdomains like live.bilibili.com and space.bilibili.com
    assertEquals(
      "https://live.bilibili.com/12345",
      runtime
        .cleanUrlSync("https://live.bilibili.com/12345?broadcast_type=0&spm_id_from=333", mask)
        .cleanedUrl,
    )
  }

  @Test
  fun expandsShortLinksAndBodyRedirectsViaIrNetworkResolver() = runBlocking {
    val (runtime, _) = buildRealUntrackerRuntime()
    val mask = IrSource.UNTRACKER.mask

    val fakeResolver =
      object : IrNetworkResolver {
        override suspend fun fetchRedirectLocation(url: Url): String? =
          when (url.toString()) {
            "https://b23.tv/abc123" ->
              "https://www.bilibili.com/video/BV1xx411c7mD?spm_id_from=333&p=1&t=88"
            "https://xhslink.com/xyz" ->
              "https://www.xiaohongshu.com/explore/65a1?xsec_token=sec99&app_platform=android"
            "https://a.co/d/hop1" -> "https://amzn.to/hop2"
            "https://amzn.to/hop2" ->
              "https://www.amazon.com/dp/B08N5WRWNW/ref=sr_1_1?tag=track&psc=1"
            "https://b23.tv/loopA" -> "https://b23.tv/loopB"
            "https://b23.tv/loopB" -> "https://b23.tv/loopA"
            else -> null
          }

        override suspend fun fetchBodyText(url: Url): String? =
          if (url.host == "m.tb.cn") {
            "<script>var url = 'https://item.taobao.com/item.htm?id=777888&ut_sk=1.2.3';</script>"
          } else {
            null
          }
      }

    // b23.tv -> bilibili -> cleaned query
    assertEquals(
      "https://www.bilibili.com/video/BV1xx411c7mD?t=88",
      runtime.cleanUrl("https://b23.tv/abc123", mask, networkResolver = fakeResolver).cleanedUrl,
    )

    // xhslink.com -> xiaohongshu -> keeps xsec_token
    assertEquals(
      "https://www.xiaohongshu.com/explore/65a1?xsec_token=sec99",
      runtime.cleanUrl("https://xhslink.com/xyz", mask, networkResolver = fakeResolver).cleanedUrl,
    )

    // Multi-hop short link -> Amazon query clear + /ref= path strip
    assertEquals(
      "https://www.amazon.com/dp/B08N5WRWNW/",
      runtime.cleanUrl("https://a.co/d/hop1", mask, networkResolver = fakeResolver).cleanedUrl,
    )

    // m.tb.cn HTML body regex extraction -> Taobao retain id
    assertEquals(
      "https://item.taobao.com/item.htm?id=777888",
      runtime.cleanUrl("https://m.tb.cn/h.5abc", mask, networkResolver = fakeResolver).cleanedUrl,
    )

    // Cycle terminates safely without infinite loop
    val loopRes = runtime.cleanUrl("https://b23.tv/loopA", mask, networkResolver = fakeResolver)
    assertTrue(loopRes.cleanedUrl.startsWith("https://b23.tv/loop"))

    // Network miss fails safely without throwing
    assertEquals(
      "https://b23.tv/offline",
      runtime.cleanUrl("https://b23.tv/offline", mask, networkResolver = fakeResolver).cleanedUrl,
    )
  }

  @Test
  fun cleansMajorSitesRedirectionsPathRewritesAndOptInOldReddit() {
    val (runtime, module) = buildRealUntrackerRuntime()
    val mask = IrSource.UNTRACKER.mask

    // Common redirections (Zhihu, Douban, search.app)
    assertEquals(
      "https://example.com/post?id=1",
      runtime
        .cleanUrlSync(
          "https://link.zhihu.com/?target=https%3A%2F%2Fexample.com%2Fpost%3Fid%3D1%26utm_source%3Dzhihu",
          mask,
        )
        .cleanedUrl,
    )
    assertEquals(
      "https://example.com/book",
      runtime
        .cleanUrlSync(
          "https://www.douban.com/link2/?url=https%3A%2F%2Fexample.com%2Fbook%3Ffbclid%3D9",
          mask,
        )
        .cleanedUrl,
    )

    // Common analytics & ads
    assertEquals(
      "https://example.org/article?page=2",
      runtime
        .cleanUrlSync(
          "https://example.org/article?utm_source=x&stm_medium=y&ref=nav&fbclid=1&gbraid=2&page=2",
          mask,
        )
        .cleanedUrl,
    )

    // Amazon path rewrite + query clear
    assertEquals(
      "https://www.amazon.co.jp/dp/B09XYZ/",
      runtime
        .cleanUrlSync("https://www.amazon.co.jp/dp/B09XYZ/ref=pd_bxgy_1?pd_rd_r=abc", mask)
        .cleanedUrl,
    )

    // Pinterest path rewrite + query clear
    assertEquals(
      "https://www.pinterest.com/pin/12345/",
      runtime
        .cleanUrlSync("https://www.pinterest.com/pin/12345/sent/?invite_code=xyz", mask)
        .cleanedUrl,
    )

    // Stack Exchange user ID suffix strip
    assertEquals(
      "https://stackoverflow.com/a/123456",
      runtime.cleanUrlSync("https://stackoverflow.com/a/123456/987654", mask).cleanedUrl,
    )

    // YouTube retains index, list, t, v and drops si
    assertEquals(
      "https://youtu.be/dQw4w9WgXcQ?t=42",
      runtime.cleanUrlSync("https://youtu.be/dQw4w9WgXcQ?si=track123&t=42", mask).cleanedUrl,
    )

    // Google Search retains q & tbm
    assertEquals(
      "https://www.google.com/search?q=kotlin&tbm=isch",
      runtime
        .cleanUrlSync("https://www.google.com/search?q=kotlin&tbm=isch&ei=xyz&oq=kot", mask)
        .cleanedUrl,
    )

    // JD.com retains skuIds/id/wareId
    assertEquals(
      "https://item.m.jd.com/product/100.html?wareId=55",
      runtime
        .cleanUrlSync("https://item.m.jd.com/product/100.html?wareId=55&gx=track&ad_od=share", mask)
        .cleanedUrl,
    )

    // X / Twitter clears all query params
    assertEquals(
      "https://x.com/user/status/12345",
      runtime.cleanUrlSync("https://x.com/user/status/12345?s=20&t=abcdef", mask).cleanedUrl,
    )

    // Old Reddit is disabled by default
    val redditUrl = "https://www.reddit.com/r/kotlin/comments/abc?context=3&share_id=xyz"
    assertEquals(
      "https://www.reddit.com/r/kotlin/comments/abc?context=3",
      runtime.cleanUrlSync(redditUrl, mask).cleanedUrl,
    )

    // Enabling Old Reddit via RuleOverrides rewrites host AND keeps Reddit param filtering
    val oldRedditGroup = module.groups.first { it.name == "Old Reddit" }
    val withOldReddit =
      RuleOverrides()
        .withGroupEnabled(
          sourceId = oldRedditGroup.sourceId,
          groupKey = oldRedditGroup.groupKey,
          defaultEnabled = oldRedditGroup.defaultEnabled,
          enabled = true,
        )
    assertEquals(
      "https://old.reddit.com/r/kotlin/comments/abc?context=3",
      runtime.cleanUrlSync(redditUrl, mask, overrides = withOldReddit).cleanedUrl,
    )
    assertEquals(
      "https://old.reddit.com/video/clip99/",
      runtime
        .cleanUrlSync("https://v.redd.it/clip99/?utm_source=share", mask, overrides = withOldReddit)
        .cleanedUrl,
    )
  }

  @Test
  fun coversEveryRemainingUpstreamSiteAndHandlesCrlfAndInvalidPayloadsGracefully() {
    val realSource = loadRealUntrackerSource()
    // 1. CRLF line endings must produce identical compilation results
    val crlfSource = realSource.replace("\n", "\r\n")
    val lfModule = UntrackerIrAdapter.compile(realSource)
    val crlfModule = UntrackerIrAdapter.compile(crlfSource)
    assertEquals(lfModule.groups.size, crlfModule.groups.size)
    assertEquals(lfModule.rules.size, crlfModule.rules.size)

    // 2. HTML error page / garbage payload returns empty rules without crashing
    val htmlModule = UntrackerIrAdapter.compile("<html><body>429 Too Many Requests</body></html>")
    assertTrue(htmlModule.rules.isEmpty())
    assertTrue(htmlModule.groups.isEmpty())

    // 3. Exhaustively verify remaining upstream site rules
    val runtime = LimiIrRuntime(LimiIrLinker.link(listOf(lfModule)))
    val mask = IrSource.UNTRACKER.mask

    assertEquals(
      "https://example.com/found",
      runtime
        .cleanUrlSync(
          "https://search.app/?link=https%3A%2F%2Fexample.com%2Ffound%3Futm_source%3Ds",
          mask,
        )
        .cleanedUrl,
    )
    assertEquals(
      "https://www.aliexpress.com/item/100500.html",
      runtime
        .cleanUrlSync("https://www.aliexpress.com/item/100500.html?spm=a2g0o&aff_fcid=1", mask)
        .cleanedUrl,
    )
    assertEquals(
      "https://movie.douban.com/subject/1292052/",
      runtime
        .cleanUrlSync("https://movie.douban.com/subject/1292052/?from=showing&dt_dapp=1", mask)
        .cleanedUrl,
    )
    assertEquals(
      "https://www.douyin.com/video/7123456",
      runtime
        .cleanUrlSync("https://www.douyin.com/video/7123456?previous_page=app_code_link", mask)
        .cleanedUrl,
    )
    assertEquals(
      "https://www.facebook.com/story.php?story_fbid=1&id=2",
      runtime
        .cleanUrlSync(
          "https://www.facebook.com/story.php?story_fbid=1&id=2&rdid=abc&share_url=xyz",
          mask,
        )
        .cleanedUrl,
    )
    assertEquals(
      "https://m.facebook.com/reel/999",
      runtime.cleanUrlSync("https://m.facebook.com/reel/999?s=yWDuG2&fs=e", mask).cleanedUrl,
    )
    assertEquals(
      "https://www.instagram.com/p/C12345/",
      runtime
        .cleanUrlSync("https://www.instagram.com/p/C12345/?igsh=MzRlODBiNWFlZA==", mask)
        .cleanedUrl,
    )
    assertEquals(
      "https://www.kuaishou.com/short-video/3xabc",
      runtime
        .cleanUrlSync("https://www.kuaishou.com/short-video/3xabc?fid=1&cc=share_copylink", mask)
        .cleanedUrl,
    )
    assertEquals(
      "https://www.linkedin.com/posts/alice_kotlin-activity-123",
      runtime
        .cleanUrlSync("https://www.linkedin.com/posts/alice_kotlin-activity-123?rcm=track", mask)
        .cleanedUrl,
    )
    assertEquals(
      "https://y.music.163.com/m/song?id=186016",
      runtime
        .cleanUrlSync("https://y.music.163.com/m/song?id=186016&userid=99&dlt=0846", mask)
        .cleanedUrl,
    )
    assertEquals(
      "https://www.netflix.com/title/80057281",
      runtime.cleanUrlSync("https://www.netflix.com/title/80057281?s=a&trkid=123", mask).cleanedUrl,
    )
    assertEquals(
      "https://www.xiaohongshu.com/discovery/item/65abc?xsec_token=tok1",
      runtime
        .cleanUrlSync(
          "https://www.xiaohongshu.com/discovery/item/65abc?xsec_token=tok1&xsec_source=pc_feed",
          mask,
        )
        .cleanedUrl,
    )
    assertEquals(
      "https://post.smzdm.com/p/a123/",
      runtime.cleanUrlSync("https://post.smzdm.com/p/a123/?zdm_ss=Android", mask).cleanedUrl,
    )
    assertEquals(
      "https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT",
      runtime
        .cleanUrlSync("https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT?si=abc123", mask)
        .cleanedUrl,
    )
    assertEquals(
      "https://detail.tmall.com/item.htm?id=556677",
      runtime
        .cleanUrlSync("https://detail.tmall.com/item.htm?id=556677&spm=a21n57&ns=1", mask)
        .cleanedUrl,
    )
    assertEquals(
      "https://www.threads.com/@user/post/C123?keep=1",
      runtime
        .cleanUrlSync("https://www.threads.com/@user/post/C123?keep=1&xmt=AQGz&slof=1", mask)
        .cleanedUrl,
    )
    assertEquals(
      "https://www.tiktok.com/@user/video/7123456",
      runtime
        .cleanUrlSync(
          "https://www.tiktok.com/@user/video/7123456?is_from_webapp=1&sender_device=pc",
          mask,
        )
        .cleanedUrl,
    )
  }
}
