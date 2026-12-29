package com.dshlite.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.file.Files

class StartupThemeTest {
    private fun parse(yaml: String): String? {
        val file = Files.createTempFile("dsh-lite-theme", ".yml").toFile()
        try {
            file.writeText(yaml)
            return StartupTheme.parsePreference(file)
        } finally {
            file.delete()
        }
    }

    @Test
    fun parsesUnquotedPreference() {
        val yaml = """
            - id: ui-theme
              name: '@deepseek-ai/dsh-client-ui-theme'
              config:
                preference: dark
        """.trimIndent()
        assertEquals("dark", parse(yaml))
    }

    @Test
    fun parsesQuotedPreferenceCaseInsensitively() {
        assertEquals("light", parse("""
            - id: ui-theme
              config:
                preference: 'light'
        """.trimIndent()))
        assertEquals("system", parse("""
            - id: ui-theme
              config:
                preference: "SYSTEM"
        """.trimIndent()))
    }

    @Test
    fun ignoresPreferenceOfOtherRows() {
        val yaml = """
            - id: ui-settings-general
              name: "@deepseek-ai/dsh-client-ui-settings-general"
              config:
                preference: light
        """.trimIndent()
        assertNull(parse(yaml))
    }

    @Test
    fun ignoresPreferenceOfRowAfterUiTheme() {
        val yaml = """
            - id: ui-theme
              name: '@deepseek-ai/dsh-client-ui-theme'
              config:
                other: value
            - id: another-row
              config:
                preference: light
        """.trimIndent()
        assertNull(parse(yaml))
    }

    @Test
    fun returnsNullWhenFileHasNoUiThemeRow() {
        assertNull(parse("# empty patch\n- id: something-else\n"))
    }

    @Test
    fun returnsNullForMissingFile() {
        val missing = Files.createTempFile("dsh-lite-missing", ".yml").toFile()
        missing.delete()
        assertNull(StartupTheme.parsePreference(missing))
    }
}
