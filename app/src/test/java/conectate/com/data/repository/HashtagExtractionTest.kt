package conectate.com.data.repository

import org.junit.Assert.assertEquals
import org.junit.Test

class HashtagExtractionTest {
    @Test fun spanishHashtagsKeepTheirAccentsAndEnye() {
        assertEquals(listOf("fútbol", "año", "canción"),
            extractHashtagNames("Gol! #Fútbol del #año con mi #canción favorita", max = 5))
    }

    @Test fun decomposedAccentsBecomeTheSameTag() {
        val decomposed = "#canción"
        assertEquals(listOf("canción"), extractHashtagNames("$decomposed #CANCIÓN", max = 5))
    }

    @Test fun limitsAndShortTagsStillApply() {
        assertEquals(listOf("uno", "dos"), extractHashtagNames("#a #uno #dos #tres", max = 2))
        assertEquals(emptyList<String>(), extractHashtagNames("sin etiquetas", max = 5))
    }
}
