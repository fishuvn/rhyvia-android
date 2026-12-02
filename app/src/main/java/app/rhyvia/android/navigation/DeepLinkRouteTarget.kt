package app.rhyvia.android.navigation

import app.rhyvia.android.notifications.ProfileHubTab

data class DeepLinkRouteTarget(
    val destination: TopLevelDestination,
    val venueSlug: String? = null,
    val forumThreadId: String? = null,
    val forumPostId: String? = null,
    val profileTab: ProfileHubTab? = null,
)
