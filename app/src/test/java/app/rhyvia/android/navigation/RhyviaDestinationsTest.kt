package app.rhyvia.android.navigation

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RhyviaDestinationsTest {
    @Test
    fun `defines all 5 canonical top-level destinations with unique routes`() {
        val routes = TopLevelDestination.entries.map { it.route }
        assertThat(routes).containsExactly("map", "games", "songs", "community", "profile").inOrder()
    }
}
