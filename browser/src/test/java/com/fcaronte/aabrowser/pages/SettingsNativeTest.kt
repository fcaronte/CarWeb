package com.fcaronte.aabrowser.pages

import com.fcaronte.aabrowser.ui.SettingsNative
import org.junit.Assert.assertTrue
import org.junit.Test

/** Un pulsante «solo telefono» il cui nome non è tra quelli ammessi dal ponte non fa niente: lo schema e il ponte devono combaciare. */
class SettingsNativeTest {
    @Test
    fun everyPhoneButtonOfTheSchemaIsAcceptedByTheBridge() {
        val missing = mutableSetOf<String>()
        fun rows(list: List<SettingsSchema.Row>) {
            for (row in list) {
                when (row) {
                    is SettingsSchema.Buttons -> row.buttons.mapNotNull { it.nat }.forEach {
                        val name = it.substringBefore(':')
                        if (name !in SettingsNative.PHONE && name !in SettingsNative.COMMON) missing += name
                    }
                    is SettingsSchema.Group -> rows(row.rows)
                    else -> {}
                }
            }
        }
        SettingsSchema.sections(debug = true).forEach { section -> section.cards.forEach { rows(it.rows) } }
        assertTrue("azioni del telefono non ammesse dal ponte: $missing", missing.isEmpty())
    }
}
