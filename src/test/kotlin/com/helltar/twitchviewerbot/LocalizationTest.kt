package com.helltar.twitchviewerbot

import java.util.Locale
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals

class LocalizationTest {

    private fun keys(file: String) =
        Properties()
            .apply { LocalizationTest::class.java.getResourceAsStream("/$file")!!.reader().use { load(it) } }
            .stringPropertyNames()

    private fun title(languageCode: String?) =
        Localization.localizedString(Localization.TITLE_CHOOSE_CHANNEL_OR_ACTION, languageCode)

    @Test
    fun `both languages have the same keys`() {
        assertEquals(keys("language.properties"), keys("language_uk.properties"))
    }

    @Test
    fun `a language without texts is answered in english whatever the machine's locale`() {
        val machine = Locale.getDefault()

        try {
            Locale.setDefault(Locale.of("uk"))

            assertEquals("<b>Your channels</b>", title("de"))
            assertEquals("<b>Your channels</b>", title("pt-br"))
            assertEquals("<b>Your channels</b>", title(null))
            assertEquals("<b>Твої канали</b>", title("uk"))
            assertEquals("<b>Твої канали</b>", title("uk-UA"))
        } finally {
            Locale.setDefault(machine)
        }
    }
}
