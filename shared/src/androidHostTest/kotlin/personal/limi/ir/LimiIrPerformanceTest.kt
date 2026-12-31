package personal.limi.ir

import io.ktor.http.Url
import kotlin.time.DurationUnit
import kotlin.time.measureTime
import kotlin.time.measureTimedValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import personal.limi.ir.adapters.BraveIrAdapter
import personal.limi.ir.adapters.BuiltinIrAdapter
import personal.limi.ir.adapters.ClearUrlsIrAdapter
import personal.limi.ir.adapters.FirefoxIrAdapter
import personal.limi.ir.adapters.UntrackerIrAdapter
import personal.limi.ir.linker.LimiIrLinker
import personal.limi.ir.model.IrSource
import personal.limi.ir.runtime.LimiIrRuntime
import personal.limi.logic.rules.cloud.brave.BraveQueryRule
import personal.limi.logic.rules.cloud.brave.DebounceRule
import personal.limi.logic.rules.cloud.brave.processCleanUrls
import personal.limi.logic.rules.cloud.brave.processDebounce
import personal.limi.logic.rules.cloud.brave.processQueryFilter
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsCatalog
import personal.limi.logic.rules.cloud.clearurlsxyz.ClearUrlsProvider
import personal.limi.logic.rules.cloud.clearurlsxyz.processClearUrls
import personal.limi.logic.rules.cloud.firefox.processQueryStripping
import personal.limi.logic.rules.common.processUTMParams

/**
 * Production-scale microbenchmark verifying Limi IR's on-device compilation latency, cross-source
 * deduplication ratio, and warm throughput speedup versus the legacy sequential multi-adapter
 * pipeline.
 */
class LimiIrPerformanceTest {

  private fun buildRealisticCorpus(): Corpus {
    val firefoxStrip =
      (setOf(
        "fbclid",
        "gclid",
        "yclid",
        "mc_eid",
        "mc_cid",
        "utm_source",
        "utm_medium",
        "utm_campaign",
        "utm_term",
        "utm_content",
        "mkt_tok",
        "igshid",
        "vero_id",
      ) + (1..67).map { "ff_track_$it" })
    val firefoxAllow = (1..25).map { "exempt$it.example.com" }.toSet()

    val braveCleanUrls = buildList {
      add(
        BraveQueryRule(
          include = listOf("*://*/*"),
          params = listOf("fbclid", "gclid", "utm_source", "utm_medium", "mc_eid"),
        ),
      )
      add(
        BraveQueryRule(
          include = listOf("*://*.amazon.*/*"),
          params = listOf("tag", "ref", "pd_rd_r", "pf_rd_p"),
        ),
      )
      repeat(58) { idx ->
        add(
          BraveQueryRule(
            include = listOf("*://*.merchant$idx.example/*"),
            params = listOf("aff_$idx", "trk_$idx", "ref"),
          ),
        )
      }
    }

    val braveQueryFilter = buildList {
      add(
        BraveQueryRule(
          include = listOf("*://*/*"),
          params = listOf("fbclid", "gclid", "yclid", "utm_campaign", "mkt_tok"),
        ),
      )
      repeat(39) { idx ->
        add(
          BraveQueryRule(
            include = listOf("*://*.partner$idx.example/*"),
            params = listOf("p_src_$idx", "fbclid"),
          ),
        )
      }
    }

    val braveDebounce = buildList {
      add(
        DebounceRule(
          include = listOf("*://go.skimresources.com/*"),
          action = "redirect",
          param = "url",
        ),
      )
      repeat(29) { idx ->
        add(
          DebounceRule(
            include = listOf("*://redir$idx.example/*"),
            action = "redirect",
            param = "u",
          ),
        )
      }
    }

    val clearUrlsProviders = LinkedHashMap<String, ClearUrlsProvider>()
    clearUrlsProviders["globalRules"] =
      ClearUrlsProvider(
        urlPattern = ".*",
        rules =
          listOf(
            "utm_source",
            "utm_medium",
            "utm_campaign",
            "utm_term",
            "utm_content",
            "fbclid",
            "gclid",
            "yclid",
            "mc_eid",
            "_ga",
            "_gl",
            "wickedid",
          ),
      )
    clearUrlsProviders["amazon"] =
      ClearUrlsProvider(
        urlPattern = "^https?://(?:www\\.)?amazon\\.com",
        rules = listOf("pd_rd_w", "pf_rd_r", "tag", "qid"),
        rawRules = listOf("/ref=[^/?#]*"),
      )
    repeat(218) { idx ->
      clearUrlsProviders["site_$idx"] =
        ClearUrlsProvider(
          urlPattern = "^https?://(?:www\\.)?site$idx\\.example",
          rules = listOf("s_trk_$idx", "s_ref_$idx", "utm_source", "fbclid", "campaign_[0-9]+"),
          rawRules = listOf("/trk_$idx=[^/?#]*"),
        )
    }
    val clearUrlsCatalog = ClearUrlsCatalog(clearUrlsProviders)

    val untrackerSource = UntrackerTestFixture.loadRealBuiltinRuleList()

    return Corpus(
      firefoxStrip = firefoxStrip,
      firefoxAllow = firefoxAllow,
      braveCleanUrls = braveCleanUrls,
      braveQueryFilter = braveQueryFilter,
      braveDebounce = braveDebounce,
      clearUrlsCatalog = clearUrlsCatalog,
      untrackerSource = untrackerSource,
    )
  }

  private fun buildWorkload(count: Int): List<String> {
    val templates =
      listOf(
        "https://www.amazon.com/dp/B08N5WRWNW/ref=sr_1_1?tag=aff&pd_rd_w=1&utm_source=x&fbclid=y&keep=1",
        "https://example.org/article/2026?utm_source=rss&utm_medium=social&gclid=99&id=42",
        "https://www.site42.example/product/7?s_trk_42=abc&fbclid=9&yclid=8&page=3",
        "https://blog.merchant15.example/post?aff_15=1&utm_campaign=spring&mc_eid=e1&q=kotlin",
        "https://go.skimresources.com/?url=https%3A%2F%2Fwww.site99.example%2Fitem%3Fs_ref_99%3D1%26gclid%3D2%26keep%3Dok",
        "https://www.exempt3.example.com/landing?gclid=keep_for_ff&fbclid=strip_by_brave&id=7",
        "https://plain.news.example/story/clean-url-without-tracking?page=2&lang=zh",
        "https://www.site180.example/view/trk_180=abc?campaign_12=x&utm_term=ir&real=true",
      )
    return List(count) { i -> templates[i % templates.size] }
  }

  @Test
  fun hostIndexedLimiIrOutperformsLegacySequentialPipelineWithEquivalentResults() {
    val corpus = buildRealisticCorpus()

    // 1. Measure cold on-device compile + link + index latency
    val (runtime, compileAndIndexDuration) =
      measureTimedValue {
        val modules =
          listOf(
            BuiltinIrAdapter.utmModule,
            FirefoxIrAdapter.compile(corpus.firefoxStrip, corpus.firefoxAllow),
            BraveIrAdapter.compileCleanUrls(corpus.braveCleanUrls),
            BraveIrAdapter.compileQueryFilter(corpus.braveQueryFilter),
            BraveIrAdapter.compileDebounce(corpus.braveDebounce),
            ClearUrlsIrAdapter.compile(corpus.clearUrlsCatalog),
            UntrackerIrAdapter.compile(corpus.untrackerSource),
          )
        val rawRuleCount = modules.sumOf { it.rules.size }
        val bundle = LimiIrLinker.link(modules)
        assertTrue(
          "Expected cross-source deduplication (raw=$rawRuleCount, linked=${bundle.rules.size})",
          bundle.rules.size < rawRuleCount,
        )
        LimiIrRuntime(bundle)
      }

    val compileMs = compileAndIndexDuration.toDouble(DurationUnit.MILLISECONDS)

    // Parity mask matching the exact 6 legacy sources (UTM + Firefox + 3x Brave + ClearURLs)
    val sixSourceMask =
      IrSource.UTM.mask or
        IrSource.FIREFOX.mask or
        IrSource.BRAVE_CLEAN_URLS.mask or
        IrSource.BRAVE_QUERY_FILTER.mask or
        IrSource.BRAVE_DEBOUNCE.mask or
        IrSource.CLEAR_URLS.mask

    // Full mask including Untracker as well
    val sevenSourceMask = sixSourceMask or IrSource.UNTRACKER.mask

    fun runLegacySixSources(rawUrl: String): String {
      var u = Url(rawUrl)
      u = processDebounce(u, corpus.braveDebounce) ?: u
      u = processUTMParams(u)
      u = processQueryStripping(u, corpus.firefoxStrip, corpus.firefoxAllow)
      u = processCleanUrls(u, corpus.braveCleanUrls)
      u = processQueryFilter(u, corpus.braveQueryFilter)
      u = processClearUrls(u, corpus.clearUrlsCatalog)
      return u.toString()
    }

    val workload = buildWorkload(1_000)

    // 2. Verify exact output equivalence on every template before timing
    for (url in workload.take(8)) {
      val legacyOut = runLegacySixSources(url)
      val irOut = runtime.cleanUrlSync(url, sixSourceMask).cleanedUrl
      assertEquals("IR output must match legacy pipeline for $url", legacyOut, irOut)
    }

    // 3. JIT warm-up
    repeat(200) { idx ->
      val u = workload[idx % workload.size]
      runLegacySixSources(u)
      runtime.cleanUrlSync(u, sixSourceMask)
      runtime.cleanUrlSync(u, sevenSourceMask)
    }

    // 4. Measure 1,000 URLs warm throughput: Legacy vs Limi IR (6 sources) vs Limi IR (7 sources
    // incl. Untracker)
    val legacyDuration = measureTime {
      for (u in workload) {
        runLegacySixSources(u)
      }
    }
    val irSixDuration = measureTime {
      for (u in workload) {
        runtime.cleanUrlSync(u, sixSourceMask)
      }
    }
    val irSevenDuration = measureTime {
      for (u in workload) {
        runtime.cleanUrlSync(u, sevenSourceMask)
      }
    }

    val legacyMs = legacyDuration.toDouble(DurationUnit.MILLISECONDS)
    val irSixMs = irSixDuration.toDouble(DurationUnit.MILLISECONDS)
    val irSevenMs = irSevenDuration.toDouble(DurationUnit.MILLISECONDS)
    val speedup = legacyMs / irSixMs.coerceAtLeast(0.001)

    val rawTotal = runtime.bundle.modules.values.sumOf { it.rawRuleCount }
    val linkedTotal = runtime.bundle.rules.size

    println(
      buildString {
        appendLine(
          "=== Limi IR Performance Benchmark (220 ClearURLs + 60/40/30 Brave + 80 Firefox + 30 Untracker) ===",
        )
        appendLine("Rules deduplication : $rawTotal raw -> $linkedTotal linked rules")
        appendLine("Cold compile+index  : ${"%.2f".format(compileMs)} ms")
        appendLine("Legacy 6-src (1000) : ${"%.2f".format(legacyMs)} ms")
        appendLine(
          "LimiIR 6-src (1000) : ${"%.2f".format(irSixMs)} ms (${"%.2f".format(speedup)}x speedup)",
        )
        appendLine("LimiIR 7-src (1000) : ${"%.2f".format(irSevenMs)} ms (incl. full Untracker)")
      },
    )

    assertTrue(
      "Compile+link+index should stay under 3000ms (was ${compileMs}ms)",
      compileMs < 3_000.0,
    )
    assertTrue(
      "Limi IR 1000-URL warm run should stay under 1000ms (was ${irSixMs}ms)",
      irSixMs < 1_000.0,
    )
    assertTrue(
      "Expected Limi IR (${"%.2f".format(irSixMs)}ms) to be faster than legacy sequential scan (${"%.2f".format(legacyMs)}ms)",
      irSixMs < legacyMs,
    )
  }

  private data class Corpus(
    val firefoxStrip: Set<String>,
    val firefoxAllow: Set<String>,
    val braveCleanUrls: List<BraveQueryRule>,
    val braveQueryFilter: List<BraveQueryRule>,
    val braveDebounce: List<DebounceRule>,
    val clearUrlsCatalog: ClearUrlsCatalog,
    val untrackerSource: String,
  )
}
