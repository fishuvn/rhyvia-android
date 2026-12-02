package app.rhyvia.android.legal

import app.rhyvia.android.core.network.RhyviaEnvironment

data class AboutAppMetadata(
    val versionName: String,
    val versionCode: Int,
    val environment: RhyviaEnvironment,
)
