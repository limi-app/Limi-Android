package personal.limi.ir

import io.ktor.http.Url
import java.io.File
import kotlin.time.DurationUnit
import kotlin.time.measureTime
import kotlin.time.measureTimedValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import personal.limi.ir.model.IrSource
import personal.limi.ir.runtime.LimiIrRuntime
import personal.limi.logic.rules.cloud.brave.parseCleanUrls
import personal.limi.logic.rules.cloud.brave.parseDebounce
import personal.limi.logic.rules.cloud.brave.parseQueryFilter
import personal.limi.logic.rules.cloud.brave.processCleanUrls
import personal.limi.logic.rules.cloud.brave.processDebounce
import personal.limi.logic.rules.cloud.brave.processQueryFilter
import personal.limi.logic.rules.cloud.clearurlsxyz.parseClearUrls
import personal.limi.logic.rules.cloud.clearurlsxyz.processClearUrls
import personal.limi.logic.rules.cloud.contentHash
import personal.limi.logic.rules.cloud.firefox.parseQueryStrippingRecords
import personal.limi.logic.rules.cloud.firefox.processQueryStripping
import personal.limi.logic.rules.common.processUTMParams

/**
 * Optional live-upstream corpus differential & benchmark test.
 *
 * Activated only when `-Dlimi.liveRulesDir=<path>` points to a local snapshot directory containing
 * `firefox.json`, `brave_clean_urls.json`, `brave_debounce.json`, `brave_query_filter.json`,
 * `clearurls.json`, `clearurls.hash`, and `untracker.kt`. Automatically skipped in offline CI when
 * the property is absent.
 */
class LiveUpstreamCorpusVerificationTest {

  @Test
  fun verifiesLiveUpstreamSixSourceDifferentialEquivalenceAndPerformance() {
    val dirPath = System.getProperty("limi.liveRulesDir") ?: System.getenv("LIMI_LIVE_RULES_DIR")
    assumeTrue(
      "Set -Dlimi.liveRulesDir to run live upstream corpus verification",
      !dirPath.isNullOrBlank(),
    )
    val dir = File(dirPath!!)
    assumeTrue("liveRulesDir must exist: $dirPath", dir.isDirectory)

    val firefoxRaw = File(dir, "firefox.json").readText()
    val braveCleanRaw = File(dir, "brave_clean_urls.json").readText()
    val braveDebounceRaw = File(dir, "brave_debounce.json").readText()
    val braveFilterRaw = File(dir, "brave_query_filter.json").readText()
    val clearUrlsRaw = File(dir, "clearurls.json").readText()
    val clearUrlsHash = File(dir, "clearurls.hash").readText().trim().lowercase()
    val untrackerRaw = File(dir, "untracker.kt").readText()

    // 1. Validate ClearURLs SHA-256 hash matches exactly as CloudRuleRepository.syncClearUrls does
    assertEquals("ClearURLs SHA-256 hash mismatch", clearUrlsHash, contentHash(clearUrlsRaw))

    // 2. Parse all 6 live upstream files
    val firefoxData = parseQueryStrippingRecords(firefoxRaw)
    val braveClean = parseCleanUrls(braveCleanRaw)
    val braveDebounce = parseDebounce(braveDebounceRaw)
    val braveFilter = parseQueryFilter(braveFilterRaw)
    val clearUrls = parseClearUrls(clearUrlsRaw)

    // 3. Compile + link + index into Rust LimiIrRuntime and measure real cold latency
    val (runtime, compileDuration) =
      measureTimedValue {
        val bundle =
          LimiIrEngine.compileBundle(
            IrSourceInputs(
              firefoxJson = firefoxRaw,
              braveCleanUrlsRaw = braveCleanRaw,
              braveDebounceRaw = braveDebounceRaw,
              braveQueryFilterRaw = braveFilterRaw,
              clearUrlsRaw = clearUrlsRaw,
              untrackerRaw = untrackerRaw,
            ),
          )
        LimiIrRuntime(bundle)
      }

    val rawTotal = runtime.bundle.modules.values.sumOf { it.rawRuleCount }
    val linkedTotal = runtime.bundle.rules.size
    val clearUrlsGroupCount = runtime.bundle.groupsBySource[IrSource.CLEAR_URLS.id]?.size ?: 0
    val untrackerGroups = runtime.bundle.groupsBySource[IrSource.UNTRACKER.id].orEmpty()
    val untrackerSupportedCount = untrackerGroups.count { it.supported }

    assertTrue(
      "Expected >150 live ClearURLs groups, got $clearUrlsGroupCount",
      clearUrlsGroupCount > 150,
    )
    assertTrue(
      "Expected >=28 supported live Untracker groups, got $untrackerSupportedCount",
      untrackerSupportedCount >= 28,
    )
    assertTrue("Expected real deduplication ($rawTotal -> $linkedTotal)", linkedTotal < rawTotal)

    // 4. Real-world differential test URLs covering major live
    // ClearURLs/Brave/Firefox/Amazon/Google/Bilibili/YouTube/Reddit/Twitter/GitHub/Shopee/Ebay/Facebook
    val realWorldUrls =
      listOf(
        "https://www.amazon.com/dp/B08N5WRWNW/ref=sr_1_1?tag=test-20&pd_rd_w=abc&pf_rd_p=xyz&qid=12345&sr=8-1&utm_source=x&fbclid=y&psc=1",
        "https://www.amazon.co.jp/dp/B09XYZ/ref=pd_bxgy_1?pd_rd_r=1&tag=jp&th=1",
        "https://www.google.com/search?q=kotlin+multiplatform&ei=abc&ved=123&oq=kot&gs_lcp=xyz&utm_source=g&fbclid=1",
        "https://www.youtube.com/watch?v=dQw4w9WgXcQ&si=track123&feature=youtu.be&t=42&utm_campaign=share",
        "https://youtu.be/dQw4w9WgXcQ?si=track123&t=42",
        "https://www.bilibili.com/video/BV1xx411c7mD?spm_id_from=333.1007&vd_source=abc&p=1&t=30",
        "https://m.bilibili.com/video/BV1xx411c7mD?spm_id_from=333&bsource=share&t=90",
        "https://www.facebook.com/reel/123456?fbclid=abc&mibextid=xyz&__cft__[0]=1&keep=1",
        "https://www.instagram.com/p/C12345/?igshid=abc&utm_source=ig_web_copy_link",
        "https://twitter.com/user/status/123456?s=20&t=abcdef&ref_src=twsrc",
        "https://x.com/user/status/123456?s=20&t=abcdef",
        "https://www.reddit.com/r/androiddev/comments/abc/title/?utm_source=share&utm_medium=web2x&context=3&share_id=99",
        "https://github.com/zhanghai/Untracker?utm_source=blog&fbclid=1&tab=readme-ov-file",
        "https://www.ebay.com/itm/123456789?hash=item123&amdata=enc&mkcid=1&mkrid=2&campid=3",
        "https://www.aliexpress.com/item/100500.html?spm=a2g0o&algo_pvid=1&aff_fcid=2",
        "https://www.walmart.com/ip/123456?athbdg=L1100&utm_source=w&keep=1",
        "https://www.nytimes.com/2026/01/01/tech/story.html?smid=url-share&utm_source=ny&fbclid=1",
        "https://store.steampowered.com/app/12345/?snr=1_4_4__100&utm_source=s",
        "https://www.linkedin.com/posts/alice_kotlin-activity-123?trk=public_post&utm_source=li",
        "https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT?si=abc123&utm_source=copy-link",
        "https://www.tiktok.com/@user/video/7123456?_r=1&_t=abc&is_from_webapp=1",
        "https://www.googleadservices.com/pagead/aclk?gclid=keep_ff&fbclid=1&utm_source=1",
        "https://www.imdb.com/title/tt0111161/?ref_=nv_sr_srsg_0&utm_source=share",
        "https://www.bbc.com/news/world-12345?at_medium=RSS&at_campaign=KARANGA&utm_source=rss",
        "https://www.etsy.com/listing/12345/item?ga_order=most_relevant&ref=sr_gallery-1-1&organic_search_click=1",
        "https://www.goodreads.com/book/show/12345?from_search=true&qid=abc&rank=1",
        "https://www.forbes.com/sites/author/2026/01/01/title/?sh=12345678&utm_source=f",
        "https://example.org/plain-article?page=2&lang=zh&utm_source=newsletter&gclid=99&fbclid=88&mc_eid=77&yclid=66",
        "https://example.org/clean-no-tracking?id=42&sort=asc#section-3",
        "https://example.org/with-fragment-track?id=1#utm_source=frag&fbclid=2&anchor=top",
      )

    // 5. Differential verification PER SOURCE individually (guarantees 100% parity for every single
    // adapter!)
    val perSourceChecks: List<Pair<String, (String) -> Pair<String, String>>> =
      listOf(
        "UTM" to
          { u ->
            processUTMParams(Url(u)).toString() to
              runtime.cleanUrlSync(u, IrSource.UTM.mask).cleanedUrl
          },
        "Firefox" to
          { u ->
            processQueryStripping(Url(u), firefoxData.stripList, firefoxData.allowList)
              .toString() to runtime.cleanUrlSync(u, IrSource.FIREFOX.mask).cleanedUrl
          },
        "BraveCleanUrls" to
          { u ->
            processCleanUrls(Url(u), braveClean).toString() to
              runtime.cleanUrlSync(u, IrSource.BRAVE_CLEAN_URLS.mask).cleanedUrl
          },
        "BraveQueryFilter" to
          { u ->
            processQueryFilter(Url(u), braveFilter).toString() to
              runtime.cleanUrlSync(u, IrSource.BRAVE_QUERY_FILTER.mask).cleanedUrl
          },
        "BraveDebounce" to
          { u ->
            (processDebounce(Url(u), braveDebounce) ?: Url(u)).toString() to
              runtime.cleanUrlSync(u, IrSource.BRAVE_DEBOUNCE.mask).cleanedUrl
          },
        "ClearURLs" to
          { u ->
            processClearUrls(Url(u), clearUrls).toString() to
              runtime.cleanUrlSync(u, IrSource.CLEAR_URLS.mask).cleanedUrl
          },
      )

    // Compare semantic URL components because Rust Limi-IR preserves untouched raw query syntax
    // (e.g. `__cft__[0]=1`) losslessly while legacy Ktor URLBuilder re-encodes `[` / `]` as
    // `%5B` / `%5D`.
    fun sameUrl(legacy: String, ir: String): Boolean {
      if (legacy == ir) return true
      val a = Url(legacy)
      val b = Url(ir)
      return a.protocol == b.protocol &&
        a.host.equals(b.host, ignoreCase = true) &&
        a.port == b.port &&
        a.encodedPath == b.encodedPath &&
        a.parameters.entries() == b.parameters.entries() &&
        a.encodedFragment == b.encodedFragment
    }

    val mismatches = mutableListOf<String>()
    for ((sourceName, checkFn) in perSourceChecks) {
      for (u in realWorldUrls) {
        val (legacy, ir) = checkFn(u)
        if (!sameUrl(legacy, ir)) {
          mismatches += "[$sourceName] $u\n  legacy=$legacy\n  ir    =$ir"
        }
      }
    }

    // Also test combined 6-source parity (UTM + Firefox + 3x Brave + ClearURLs)
    val sixMask =
      IrSource.UTM.mask or
        IrSource.FIREFOX.mask or
        IrSource.BRAVE_CLEAN_URLS.mask or
        IrSource.BRAVE_DEBOUNCE.mask or
        IrSource.BRAVE_QUERY_FILTER.mask or
        IrSource.CLEAR_URLS.mask

    fun runLegacySix(u: String): String {
      var cur = Url(u)
      cur = processDebounce(cur, braveDebounce) ?: cur
      cur = processUTMParams(cur)
      cur = processQueryStripping(cur, firefoxData.stripList, firefoxData.allowList)
      cur = processCleanUrls(cur, braveClean)
      cur = processQueryFilter(cur, braveFilter)
      cur = processClearUrls(cur, clearUrls)
      return cur.toString()
    }

    for (u in realWorldUrls) {
      val legacy = runLegacySix(u)
      val ir = runtime.cleanUrlSync(u, sixMask).cleanedUrl
      if (!sameUrl(legacy, ir)) {
        mismatches += "[COMBINED-6] $u\n  legacy=$legacy\n  ir    =$ir"
      }
    }

    assertTrue(
      "Found ${mismatches.size} live-upstream differential mismatches:\n${mismatches.joinToString("\n")}",
      mismatches.isEmpty(),
    )

    // 6. Benchmark 1,000 real-world URLs on ACTUAL LIVE UPSTREAM DATA
    val workload = List(1_000) { realWorldUrls[it % realWorldUrls.size] }
    repeat(200) { idx ->
      val u = workload[idx % workload.size]
      runLegacySix(u)
      runtime.cleanUrlSync(u, sixMask)
      runtime.cleanUrlSync(u, sixMask or IrSource.UNTRACKER.mask)
    }

    val legacyDuration = measureTime { for (u in workload) runLegacySix(u) }
    val irSixDuration = measureTime { for (u in workload) runtime.cleanUrlSync(u, sixMask) }
    val irSevenDuration = measureTime {
      for (u in workload) runtime.cleanUrlSync(u, sixMask or IrSource.UNTRACKER.mask)
    }

    val compileMs = compileDuration.toDouble(DurationUnit.MILLISECONDS)
    val legacyMs = legacyDuration.toDouble(DurationUnit.MILLISECONDS)
    val irSixMs = irSixDuration.toDouble(DurationUnit.MILLISECONDS)
    val irSevenMs = irSevenDuration.toDouble(DurationUnit.MILLISECONDS)
    val speedup = legacyMs / irSixMs.coerceAtLeast(0.001)

    println(
      buildString {
        appendLine("=== LIVE UPSTREAM 6-SOURCE CORPUS VERIFICATION ===")
        appendLine(
          "Live sources        : Firefox(${firefoxData.stripList.size}/${firefoxData.allowList.size}) + Brave(${braveClean.size}/${braveDebounce.size}/${braveFilter.size}) + ClearURLs($clearUrlsGroupCount groups) + Untracker($untrackerSupportedCount/${untrackerGroups.size} groups)",
        )
        appendLine("Rules deduplication : $rawTotal raw -> $linkedTotal linked rules")
        appendLine("Cold compile+index  : ${"%.2f".format(compileMs)} ms")
        appendLine("Differential checks : ${realWorldUrls.size * 7} live checks, 0 mismatches")
        appendLine("Legacy 6-src (1000) : ${"%.2f".format(legacyMs)} ms")
        appendLine(
          "LimiIR 6-src (1000) : ${"%.2f".format(irSixMs)} ms (${"%.2f".format(speedup)}x speedup)",
        )
        appendLine("LimiIR 7-src (1000) : ${"%.2f".format(irSevenMs)} ms (incl. live Untracker)")
      },
    )

    assertTrue(
      "Live Limi IR ($irSixMs ms) must outperform legacy ($legacyMs ms)",
      irSixMs < legacyMs,
    )
  }
}
