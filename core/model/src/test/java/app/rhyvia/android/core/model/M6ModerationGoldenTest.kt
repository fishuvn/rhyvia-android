package app.rhyvia.android.core.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Test

@Serializable
private data class M6GoldenFixture(
    val version: String,
    val permissionMatrixCases: List<M6PermissionCase>,
    val abuseReportValidationCases: List<M6AbuseValidationCase>,
    val queueTransitionCases: List<M6QueueTransitionCase>,
    val forumModerationTransitionCases: List<M6ForumModCase>,
)

@Serializable
private data class M6PermissionCase(
    val name: String,
    val isAuthenticated: Boolean,
    val role: String? = null,
    val isBanned: Boolean,
    val isOfflineStale: Boolean,
    val canWriteCommunity: Boolean,
    val canSubmitAbuseReport: Boolean,
    val canAccessModeration: Boolean,
    val canModerateForum: Boolean,
    val canReviewQueues: Boolean,
    val canReadModerationAudit: Boolean,
)

@Serializable
private data class M6AbuseValidationCase(
    val name: String,
    val targetType: String,
    val targetAvailable: Boolean,
    val reasonCategory: String,
    val detail: String,
    val expectedValid: Boolean,
)

@Serializable
private data class M6QueueTransitionCase(
    val name: String,
    val queue: String,
    val currentStatus: String,
    val action: String,
    val note: String,
    val expectedValid: Boolean,
    val expectedNextStatus: String? = null,
)

@Serializable
private data class M6ForumModCase(
    val name: String,
    val targetType: String,
    val initialPinned: Boolean,
    val initialLocked: Boolean,
    val initialHidden: Boolean,
    val patchPinned: Boolean? = null,
    val patchLocked: Boolean? = null,
    val patchHidden: Boolean? = null,
    val expectedPinned: Boolean,
    val expectedLocked: Boolean,
    val expectedHidden: Boolean,
)

class M6ModerationGoldenTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun loadFixture(): M6GoldenFixture {
        val text =
            requireNotNull(
                javaClass.classLoader?.getResource("m6-moderation-and-safety-golden.v1.json"),
            ).readText()
        return json.decodeFromString(M6GoldenFixture.serializer(), text)
    }

    @Test
    fun `permission matrix golden cases enforce role, suspension, and offline-stale rules`() {
        val fixture = loadFixture()
        assertThat(fixture.permissionMatrixCases).isNotEmpty()
        for (item in fixture.permissionMatrixCases) {
            val result =
                AccountSafetyEvaluator.evaluate(
                    isAuthenticated = item.isAuthenticated,
                    role = item.role,
                    isBanned = item.isBanned,
                    isOfflineStale = item.isOfflineStale,
                )
            assertThat(result.canWriteCommunity).isEqualTo(item.canWriteCommunity)
            assertThat(result.canSubmitAbuseReport).isEqualTo(item.canSubmitAbuseReport)
            assertThat(result.canAccessModeration).isEqualTo(item.canAccessModeration)
            assertThat(result.canModerateForum).isEqualTo(item.canModerateForum)
            assertThat(result.canReviewQueues).isEqualTo(item.canReviewQueues)
            assertThat(result.canReadModerationAudit).isEqualTo(item.canReadModerationAudit)
        }
    }

    @Test
    fun `abuse report validation golden cases enforce target availability and length bounds`() {
        val fixture = loadFixture()
        assertThat(fixture.abuseReportValidationCases).isNotEmpty()
        for (item in fixture.abuseReportValidationCases) {
            val targetType =
                if (item.targetType == "thread") AbuseReportTargetType.THREAD else AbuseReportTargetType.POST
            val draft =
                AbuseReportDraft(
                    targetType = targetType,
                    targetId = "11111111-1111-4111-8111-111111111111",
                    targetAvailable = item.targetAvailable,
                    reasonCategory = AbuseReportReasonCategory.fromApiValue(item.reasonCategory),
                    detail = item.detail,
                )
            assertThat(draft.validate() == null).isEqualTo(item.expectedValid)
        }
    }

    @Test
    fun `queue and forum transition golden cases match verified backend constraints`() {
        val fixture = loadFixture()
        for (item in fixture.queueTransitionCases) {
            val err =
                when (item.queue) {
                    "venue_change_request" ->
                        ModerationTransitionValidator.validateVenueRequestTransition(
                            currentStatus = item.currentStatus,
                            action = item.action,
                            note = item.note,
                        )
                    "problem_report" ->
                        ModerationTransitionValidator.validateProblemReportTransition(
                            targetStatus = item.action,
                            note = item.note,
                        )
                    else ->
                        ModerationTransitionValidator.validateContentFlagTransition(
                            currentStatus = item.currentStatus,
                            targetStatus = item.action,
                        )
                }
            assertThat(err == null).isEqualTo(item.expectedValid)
        }
        for (item in fixture.forumModerationTransitionCases) {
            val patch =
                ForumThreadModerationPatch(
                    isPinned = item.patchPinned,
                    isLocked = item.patchLocked,
                    isHidden = item.patchHidden,
                )
            assertThat(patch.hasChanges()).isTrue()
            assertThat(item.patchPinned ?: item.initialPinned).isEqualTo(item.expectedPinned)
            assertThat(item.patchLocked ?: item.initialLocked).isEqualTo(item.expectedLocked)
            assertThat(item.patchHidden ?: item.initialHidden).isEqualTo(item.expectedHidden)
        }
    }
}
