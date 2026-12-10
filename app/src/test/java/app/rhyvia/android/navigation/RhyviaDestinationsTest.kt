package app.rhyvia.android.navigation

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RhyviaDestinationsTest {
    @Test
    fun `defines all 4 canonical top-level destinations with unique routes`() {
        val routes = TopLevelDestination.entries.map { it.route }
        assertThat(routes).containsExactly("map", "songs", "community", "profile").inOrder()
    }
}
