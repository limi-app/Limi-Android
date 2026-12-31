package personal.limi.logic.rule.cloud

import io.ktor.http.Url
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import personal.limi.logic.rules.cloud.CloudRuleRepository

class CloudRuleRepositoryAuthTest {

  @Test
  fun attachesGitHubAuthOnlyForHttpsGitHubHosts() {
    assertTrue(
      CloudRuleRepository.shouldAttachGitHubAuth(
        Url("https://raw.githubusercontent.com/zhanghai/Untracker/master/BuiltinRuleList.kt"),
      ),
    )
    assertTrue(
      CloudRuleRepository.shouldAttachGitHubAuth(
        Url("https://api.github.com/repos/brave/adblock-lists"),
      ),
    )
    assertTrue(
      CloudRuleRepository.shouldAttachGitHubAuth(Url("https://github.com/zhanghai/Untracker")),
    )

    // Non-GitHub rule sources must NEVER receive the user's GitHub PAT
    assertFalse(
      CloudRuleRepository.shouldAttachGitHubAuth(
        Url(
          "https://firefox.settings.services.mozilla.com/v1/buckets/main/collections/query-stripping/records",
        ),
      ),
    )
    assertFalse(
      CloudRuleRepository.shouldAttachGitHubAuth(
        Url("https://rules1.clearurls.xyz/data.minify.json"),
      ),
    )

    // Plaintext HTTP and lookalike domains must be rejected
    assertFalse(
      CloudRuleRepository.shouldAttachGitHubAuth(
        Url("http://raw.githubusercontent.com/brave/adblock-lists/master/clean-urls.json"),
      ),
    )
    assertFalse(
      CloudRuleRepository.shouldAttachGitHubAuth(Url("https://evil-github.com/payload")),
    )
    assertFalse(
      CloudRuleRepository.shouldAttachGitHubAuth(
        Url("https://github.com.attacker.example/payload"),
      ),
    )
  }

  @Test
  fun formatsBearerHeaderSafelyAndRejectsBlankOrHeaderInjectionTokens() {
    val ghUrl = Url("https://raw.githubusercontent.com/brave/adblock-lists/master/clean-urls.json")
    val mozUrl = Url("https://firefox.settings.services.mozilla.com/v1/records")

    assertEquals(
      "Bearer ghp_exampleToken123",
      CloudRuleRepository.buildGitHubAuthHeader(ghUrl, "  ghp_exampleToken123  "),
    )
    assertNull(CloudRuleRepository.buildGitHubAuthHeader(ghUrl, ""))
    assertNull(CloudRuleRepository.buildGitHubAuthHeader(ghUrl, "   "))
    assertNull(CloudRuleRepository.buildGitHubAuthHeader(ghUrl, "ghp_bad\r\nX-Injected: 1"))
    assertNull(CloudRuleRepository.buildGitHubAuthHeader(mozUrl, "ghp_exampleToken123"))
  }
}
