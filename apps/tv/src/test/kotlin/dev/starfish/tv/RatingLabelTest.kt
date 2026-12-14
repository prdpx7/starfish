package dev.starfish.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Posters show a score only when there is a real one, always with one decimal. */
class RatingLabelTest {
    @Test fun aScoreHasOneDecimalAndNoScoreShowsNothing() {
        assertEquals("7.8", ratingLabel(7.84))
        assertEquals("7.0", ratingLabel(7.0))
        assertEquals("10.0", ratingLabel(10.0))
        assertNull(ratingLabel(null))
        assertNull(ratingLabel(0.0), "TMDB sends 0 for a title nobody has rated")
        assertNull(ratingLabel(54.0))
    }

    private fun assertNull(value: Any?, message: String) = org.junit.Assert.assertNull(message, value)
}
