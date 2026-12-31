package personal.limi.tear

import dev.tear.host.TearTest
import dev.tear.host.serveTests

/** Single source of truth for all Anomaly Tear model tests served by `:shared`. */
val ALL_LIMI_TEAR_TESTS: List<TearTest<*>> =
  listOf(
    LimiRulePipelineTearTest(),
    LimiExtractRedirectTearTest(),
    LimiCloudAdaptersTearTest(),
    LimiIrDifferentialTearTest(),
  )

/**
 * Entry point for Anomaly Tear's host protocol v4 (`TEAR_CHANNEL_FDS`, `TEAR_SOCKET`, or stdio).
 *
 * Build the launcher with `./gradlew :shared:prepareTearHost`, then run: `tear test --host
 * shared/build/tear-host/limi-tear-host --runs 200`
 */
fun main() {
  serveTests(ALL_LIMI_TEAR_TESTS)
}
