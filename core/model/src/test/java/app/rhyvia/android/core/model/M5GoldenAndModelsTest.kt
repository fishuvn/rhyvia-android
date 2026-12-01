package app.rhyvia.android.core.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Test

class M5GoldenAndModelsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class GoldenFixture(
        val version: String,
        val markdownCases: List<MarkdownCase>,
        val forumDeepLinkCases: List<ForumDeepLinkCase>,
    )

    @Serializable
    private data class MarkdownCase(
        val name: String,
        val input: String,
        val expectedBlockTypes: List<String>,
        val expectedSafeLinks: List<String>,
        val expectedPlainTextContains: List<String>,
        val forbiddenPlainTextContains: List<String>,
    )

    @Serializable
    private data class ForumDeepLinkCase(
        val rawPath: String,
        val valid: Boolean,
        val threadId: String? = null,
        val postId: String? = null,
    )

    @Test
    fun `shared M5 golden fixture verifies safe Markdown parsing and unsafe scheme demotion`() {
        val raw =
            requireNotNull(javaClass.classLoader?.getResourceAsStream("m5-markdown-and-forum-golden.v1.json"))
                .bufferedReader()
                .readText()
        val fixture = json.decodeFromString<GoldenFixture>(raw)
        assertThat(fixture.markdownCases).isNotEmpty()

        fixture.markdownCases.forEach { tc ->
            val blocks = SafeMarkdownParser.parse(tc.input)
            val types =
                blocks.map { block ->
                    when (block) {
                        is SafeBlock.Heading -> "heading"
                        is SafeBlock.Paragraph -> "paragraph"
                        is SafeBlock.BulletList -> "list"
                        is SafeBlock.CodeBlock -> "codeblock"
                    }
                }
            assertThat(types).isEqualTo(tc.expectedBlockTypes)
            assertThat(SafeMarkdownParser.extractSafeLinks(blocks)).isEqualTo(tc.expectedSafeLinks)
            val plain = SafeMarkdownParser.extractPlainText(blocks)
            tc.expectedPlainTextContains.forEach { expected -> assertThat(plain).contains(expected) }
            tc.forbiddenPlainTextContains.forEach { forbidden -> assertThat(plain).doesNotContain(forbidden) }
        }
    }

    @Test
    fun `shared M5 golden fixture verifies forum deep-link validation`() {
        val raw =
            requireNotNull(javaClass.classLoader?.getResourceAsStream("m5-markdown-and-forum-golden.v1.json"))
                .bufferedReader()
                .readText()
        val fixture = json.decodeFromString<GoldenFixture>(raw)
        fixture.forumDeepLinkCases.forEach { tc ->
            val parsed = DeepLinkValidator.parse(tc.rawPath)
            if (tc.valid) {
                assertThat(parsed).isInstanceOf(RhyviaDeepLink.ForumThread::class.java)
                val link = parsed as RhyviaDeepLink.ForumThread
                assertThat(link.threadId).isEqualTo(tc.threadId)
                assertThat(link.postId).isEqualTo(tc.postId)
            } else {
                assertThat(parsed).isNull()
            }
        }
    }

    @Test
    fun `forum drafts and profile edit draft enforce backend CHECK constraints`() {
        val catId = "00000000-0000-4000-8000-000000000001"
        val threadId = "11111111-1111-4111-8111-111111111111"
        assertThat(ForumThreadDraft(categoryId = catId, title = "Hi", body = "Valid body text").validate()).isNotNull()
        assertThat(ForumThreadDraft(categoryId = catId, title = "Valid", body = "1234").validate()).isNotNull()
        assertThat(ForumThreadDraft(categoryId = catId, title = "Valid", body = "Valid body").validate()).isNull()

        assertThat(ForumReplyDraft(threadId = threadId, body = "   ").validate()).isNotNull()
        assertThat(ForumReplyDraft(threadId = threadId, body = "Nice cabinet!").validate()).isNull()

        assertThat(ProfileEditDraft(username = "ab").validate()).isNotNull()
        assertThat(ProfileEditDraft(username = "bad user!").validate()).isNotNull()
        assertThat(ProfileEditDraft(username = "rhyvia_player", homeCountry = "JPN").validate()).isNotNull()
        assertThat(ProfileEditDraft(username = "rhyvia_player", displayName = "Rhyvia", homeCountry = "jp").validate())
            .isNull()
        assertThat(AccountDeletionContract.isConfirmationValid("DELETE")).isTrue()
        assertThat(AccountDeletionContract.isConfirmationValid("delete")).isFalse()
    }
}
