package personal.limi.tear

import dev.tear.host.json.JsonArray
import dev.tear.host.json.JsonBool
import dev.tear.host.json.JsonNull
import dev.tear.host.json.JsonObject
import dev.tear.host.json.JsonParser
import dev.tear.host.json.JsonString
import dev.tear.host.json.JsonValue
import dev.tear.host.json.JsonWriter
import dev.tear.host.json.asLong
import dev.tear.host.json.jsonArr
import dev.tear.host.json.jsonBool
import dev.tear.host.json.jsonInt
import dev.tear.host.json.jsonLong
import dev.tear.host.json.jsonObj
import dev.tear.host.json.jsonStr
import dev.tear.host.serveTestsOn
import java.util.ArrayDeque
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JUnit 4 protocol harness verifying [ALL_LIMI_TEAR_TESTS] over Tear host protocol v4 so `./gradlew
 * :shared:testAndroidHostTest` continuously guards clean invariants and planted-bug detection even
 * without the external `tear` CLI binary.
 */
class LimiTearHostTest {

  @Test
  fun describeReportsAllRegisteredTests() {
    val frames = Frames()
    val describeId = frames.describe()

    val replies = serve(frames)
    val reply = replies.getValue(describeId)
    assertTrue("describe ok: $reply", reply.isOk())
    val result = reply["result"] as JsonObject
    val tests = (result["tests"] as JsonArray).items.map { it as JsonObject }
    assertEquals(4, tests.size)
    assertEquals(
      listOf(
        LIMI_TEAR_TEST_ID,
        LIMI_EXTRACT_REDIRECT_TEST_ID,
        LIMI_CLOUD_ADAPTERS_TEST_ID,
        LIMI_IR_DIFF_TEST_ID,
      ),
      tests.map { it.text("id") },
    )
    assertEquals(
      listOf(
        LIMI_PLANTED_BUG,
        LIMI_EXTRACT_PLANTED_BUG,
        LIMI_CLOUD_ADAPTERS_PLANTED_BUG,
        LIMI_IR_DIFF_PLANTED_BUG,
      ),
      tests.map { it.text("bug") },
    )
  }

  @Test
  fun pipelineCleanSequencePassesAllInvariants() {
    val frames = Frames()
    val openId = frames.open(testId = LIMI_TEAR_TEST_ID, node = "pipeline", bug = null)
    val toggleIncognito = frames.act("pipeline", toggleAction("incognito", true))
    val replyToggle = frames.reply("pipeline")
    val check1 = frames.check()
    val toggleClearUrls = frames.act("pipeline", toggleAction("clearUrls", true))
    val replyClearUrls = frames.reply("pipeline")
    val toggleDebounce = frames.act("pipeline", toggleAction("braveDebounce", true))
    val replyDebounce = frames.reply("pipeline")
    val cleanId =
      frames.act(
        "pipeline",
        cleanAction(
          scheme = "",
          host = "www.bilibili.com",
          path = "",
          wrapDebounce = true,
          debounceStyle = "nestedSchemeInQuery",
          uppercaseTracking = true,
        ),
      )
    val replyClean = frames.reply("pipeline")
    val extractId =
      frames.act(
        "pipeline",
        jsonObj(
          "kind" to jsonStr("extractAndCleanText"),
          "scheme" to jsonStr("https://"),
          "host" to jsonStr("example.com"),
          "path" to jsonStr("/video/BV1xx411c7mD"),
          "wrapDebounce" to jsonBool(false),
          "includeSafe" to jsonBool(false),
          "includeTracking" to jsonBool(true),
          "duplicate" to jsonBool(true),
          "trailingPunctuation" to jsonStr("."),
        ),
      )
    val replyExtract = frames.reply("pipeline")
    val check2 = frames.check()
    val closeId = frames.close()

    val replies = serve(frames)
    for (id in
      listOf(
        openId,
        toggleIncognito,
        replyToggle,
        check1,
        toggleClearUrls,
        replyClearUrls,
        toggleDebounce,
        replyDebounce,
        cleanId,
        replyClean,
        extractId,
        replyExtract,
        check2,
        closeId,
      )) {
      assertTrue("frame $id should succeed: ${replies[id]}", replies.getValue(id).isOk())
    }
  }

  @Test
  fun pipelinePlantedBugTriggersIncognitoHistoryFailure() {
    val frames = Frames()
    frames.open(testId = LIMI_TEAR_TEST_ID, node = "pipeline", bug = LIMI_PLANTED_BUG)
    frames.act("pipeline", toggleAction("incognito", true))
    frames.reply("pipeline")
    frames.act(
      "pipeline",
      cleanAction(
        scheme = "https://",
        host = "example.com",
        path = "/video/BV1xx411c7mD",
        wrapDebounce = false,
      ),
    )
    val replyClean = frames.reply("pipeline")
    frames.close()

    val replies = serve(frames)
    val failedReply = replies.getValue(replyClean)
    assertFalse("planted bug must fail: $failedReply", failedReply.isOk())
    val error = failedReply["error"] as JsonObject
    assertEquals("assert", error.text("kind"))
    val failure = error["failure"] as JsonObject
    assertEquals("incognito-no-history", failure.text("name"))
  }

  @Test
  fun extractRedirectCleanSequencePassesAndPlantedBugFails() {
    val cleanFrames = Frames()
    val openClean =
      cleanFrames.open(testId = LIMI_EXTRACT_REDIRECT_TEST_ID, node = "extractor", bug = null)
    val replaceClean =
      cleanFrames.act(
        "extractor",
        jsonObj(
          "kind" to jsonStr("replaceMultiUrl"),
          "scenario" to jsonStr("prefixOverlap"),
          "suffix" to jsonStr("."),
        ),
      )
    val replyClean = cleanFrames.reply("extractor")
    val checkClean = cleanFrames.check()
    val closeClean = cleanFrames.close()

    val cleanReplies = serve(cleanFrames)
    for (id in listOf(openClean, replaceClean, replyClean, checkClean, closeClean)) {
      assertTrue("frame $id should succeed: ${cleanReplies[id]}", cleanReplies.getValue(id).isOk())
    }

    val bugFrames = Frames()
    bugFrames.open(
      testId = LIMI_EXTRACT_REDIRECT_TEST_ID,
      node = "extractor",
      bug = LIMI_EXTRACT_PLANTED_BUG,
    )
    bugFrames.act(
      "extractor",
      jsonObj(
        "kind" to jsonStr("replaceMultiUrl"),
        "scenario" to jsonStr("prefixOverlap"),
        "suffix" to jsonStr("."),
      ),
    )
    val replyBug = bugFrames.reply("extractor")
    bugFrames.close()

    val bugReplies = serve(bugFrames)
    val failedReply = bugReplies.getValue(replyBug)
    assertFalse("planted bug must fail: $failedReply", failedReply.isOk())
    val error = failedReply["error"] as JsonObject
    assertEquals("assert", error.text("kind"))
    val failure = error["failure"] as JsonObject
    assertEquals("multi-url-replace-exact", failure.text("name"))
  }

  @Test
  fun cloudAdaptersCleanSequencePassesAndPlantedBugFails() {
    val cleanFrames = Frames()
    val openClean =
      cleanFrames.open(testId = LIMI_CLOUD_ADAPTERS_TEST_ID, node = "adapters", bug = null)
    val actClean =
      cleanFrames.act(
        "adapters",
        jsonObj("kind" to jsonStr("debounceHardening"), "mode" to jsonStr("unsafeScheme")),
      )
    val replyClean = cleanFrames.reply("adapters")
    val checkClean = cleanFrames.check()
    val closeClean = cleanFrames.close()

    val cleanReplies = serve(cleanFrames)
    for (id in listOf(openClean, actClean, replyClean, checkClean, closeClean)) {
      assertTrue("frame $id should succeed: ${cleanReplies[id]}", cleanReplies.getValue(id).isOk())
    }

    val bugFrames = Frames()
    bugFrames.open(
      testId = LIMI_CLOUD_ADAPTERS_TEST_ID,
      node = "adapters",
      bug = LIMI_CLOUD_ADAPTERS_PLANTED_BUG,
    )
    bugFrames.act(
      "adapters",
      jsonObj("kind" to jsonStr("debounceHardening"), "mode" to jsonStr("unsafeScheme")),
    )
    val replyBug = bugFrames.reply("adapters")
    bugFrames.close()

    val bugReplies = serve(bugFrames)
    val failedReply = bugReplies.getValue(replyBug)
    assertFalse("planted bug must fail: $failedReply", failedReply.isOk())
    val error = failedReply["error"] as JsonObject
    assertEquals("assert", error.text("kind"))
    val failure = error["failure"] as JsonObject
    assertEquals("debounce-rejects-unsafe-scheme", failure.text("name"))
  }

  @Test
  fun irDifferentialCleanSequencePassesAndPlantedBugFails() {
    val compareOnExemptHost =
      jsonObj(
        "kind" to jsonStr("compareUrl"),
        "scheme" to jsonStr("https://"),
        "host" to jsonStr("www.googleadservices.com"),
        "path" to jsonStr("/article"),
        "wrapper" to jsonStr("none"),
        "includeFragment" to jsonBool(true),
        "uppercase" to jsonBool(false),
      )

    val cleanFrames = Frames()
    val openClean = cleanFrames.open(testId = LIMI_IR_DIFF_TEST_ID, node = "diff", bug = null)
    val actClean = cleanFrames.act("diff", compareOnExemptHost)
    val replyClean = cleanFrames.reply("diff")
    val checkClean = cleanFrames.check()
    val closeClean = cleanFrames.close()

    val cleanReplies = serve(cleanFrames)
    for (id in listOf(openClean, actClean, replyClean, checkClean, closeClean)) {
      assertTrue("frame $id should succeed: ${cleanReplies[id]}", cleanReplies.getValue(id).isOk())
    }

    val bugFrames = Frames()
    bugFrames.open(testId = LIMI_IR_DIFF_TEST_ID, node = "diff", bug = LIMI_IR_DIFF_PLANTED_BUG)
    bugFrames.act("diff", compareOnExemptHost)
    val replyBug = bugFrames.reply("diff")
    bugFrames.close()

    val bugReplies = serve(bugFrames)
    val failedReply = bugReplies.getValue(replyBug)
    assertFalse("planted bug must fail: $failedReply", failedReply.isOk())
    val error = failedReply["error"] as JsonObject
    assertEquals("assert", error.text("kind"))
    val failure = error["failure"] as JsonObject
    assertEquals("ir-matches-legacy", failure.text("name"))
  }

  private fun toggleAction(rule: String, enabled: Boolean): JsonObject =
    jsonObj(
      "kind" to jsonStr("toggle"),
      "rule" to jsonStr(rule),
      "enabled" to jsonBool(enabled),
    )

  private fun cleanAction(
    scheme: String,
    host: String,
    path: String,
    wrapDebounce: Boolean,
    debounceStyle: String = "absolute",
    uppercaseTracking: Boolean = false,
  ): JsonObject =
    jsonObj(
      "kind" to jsonStr("cleanUrl"),
      "scheme" to jsonStr(scheme),
      "host" to jsonStr(host),
      "path" to jsonStr(path),
      "wrapDebounce" to jsonBool(wrapDebounce),
      "debounceStyle" to jsonStr(debounceStyle),
      "includeSafe" to jsonBool(true),
      "includeTracking" to jsonBool(true),
      "uppercaseTracking" to jsonBool(uppercaseTracking),
    )

  private fun serve(frames: Frames): Map<Long, JsonObject> {
    val queue = ArrayDeque(frames.lines)
    val written = ArrayList<String>()
    serveTestsOn(ALL_LIMI_TEAR_TESTS, { queue.pollFirst() }, { line -> written.add(line) })
    return written.associate { line ->
      val reply = JsonParser.parse(line) as JsonObject
      reply["id"]!!.asLong!! to reply
    }
  }

  private class Frames {
    private var nextId = 1L
    val lines = ArrayList<String>()

    fun describe(): Long = add("describe")

    fun open(testId: String, node: String, bug: String?): Long =
      add(
        "open",
        mapOf(
          "test" to jsonStr(testId),
          "seed" to jsonStr("42"),
          "nowNs" to jsonStr("1"),
          "nodes" to jsonArr(jsonStr(node)),
          "urls" to JsonObject.EMPTY,
          "dataDir" to jsonStr(""),
          "bug" to (bug?.let { jsonStr(it) } ?: JsonNull),
          "restart" to JsonBool(false),
        ),
      )

    fun act(node: String, action: JsonValue): Long =
      add(
        "act",
        mapOf(
          "node" to jsonStr(node),
          "nowNs" to jsonStr("1"),
          "action" to action,
          "schedules" to JsonObject.EMPTY,
        ),
      )

    fun reply(node: String): Long =
      add(
        "reply",
        mapOf("node" to jsonStr(node), "nowNs" to jsonStr("1"), "calls" to JsonArray.EMPTY),
      )

    fun check(): Long = add("check", mapOf("nowNs" to jsonStr("1"), "calls" to JsonArray.EMPTY))

    fun close(): Long = add("close")

    private fun add(op: String, fields: Map<String, JsonValue> = emptyMap()): Long {
      val id = nextId++
      val entries = LinkedHashMap<String, JsonValue>()
      entries["v"] = jsonInt(4)
      entries["id"] = jsonLong(id)
      entries["op"] = jsonStr(op)
      entries.putAll(fields)
      lines.add(JsonWriter.write(JsonObject(entries)))
      return id
    }
  }

  private fun JsonObject.isOk(): Boolean = (this["ok"] as? JsonBool)?.value == true

  private fun JsonObject.text(key: String): String? = (this[key] as? JsonString)?.value
}
