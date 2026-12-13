package com.fcaronte.aabrowser.pages
import android.content.Context
import com.fcaronte.aabrowser.pages.SettingsSchema.Actions
import com.fcaronte.aabrowser.pages.SettingsSchema.Buttons
import com.fcaronte.aabrowser.pages.SettingsSchema.Checks
import com.fcaronte.aabrowser.pages.SettingsSchema.Toggles
import com.fcaronte.aabrowser.pages.SettingsSchema.Choice
import com.fcaronte.aabrowser.pages.SettingsSchema.Cond
import com.fcaronte.aabrowser.pages.SettingsSchema.Group
import com.fcaronte.aabrowser.pages.SettingsSchema.Heading
import com.fcaronte.aabrowser.pages.SettingsSchema.Items
import com.fcaronte.aabrowser.pages.SettingsSchema.Row
import com.fcaronte.aabrowser.pages.SettingsSchema.Stepper
import com.fcaronte.aabrowser.pages.SettingsSchema.Switch
import org.json.JSONArray
import org.json.JSONObject

/** The settings schema ([SettingsSchema]) as JSON for the settings page, with the texts in the app's language. */
internal object SettingsSchemaJson {
    fun sections(app: Context, debug: Boolean): JSONArray {
        fun text(res: Int): String? = if (res == 0) null else app.getString(res)

        fun put(target: JSONObject, name: String, value: Any?) {
            if (value != null) target.put(name, value)
        }

        fun conds(list: List<Cond>): JSONArray = JSONArray().apply {
            list.forEach { put(condition(it)) }
        }

        fun row(row: Row): JSONObject {
            val json = JSONObject()
            if (row.showIf.isNotEmpty()) json.put("showIf", conds(row.showIf))
            when (row) {
                is Switch -> {
                    json.put("type", "switch").put("key", row.key).put("label", app.getString(row.label))
                    put(json, "desc", text(row.desc))
                    put(json, "descOn", text(row.descOn))
                    put(json, "descOff", text(row.descOff))
                    row.confirm?.let {
                        json.put(
                            "confirm",
                            JSONObject().put("title", app.getString(it.title)).put("message", app.getString(it.message))
                                .put("ok", app.getString(it.ok)).put("cancel", app.getString(it.cancel))
                        )
                    }
                    row.blockedIf?.let { json.put("blocked", condition(it)) }
                    put(json, "blockedDesc", text(row.blockedDesc))
                }
                is Choice -> {
                    json.put("type", "choice").put("key", row.key).put("label", app.getString(row.label)).put("buttons", row.buttons)
                    put(json, "desc", text(row.desc))
                    if (row.optionsData != null) json.put("optionsData", row.optionsData)
                    else json.put(
                        "options",
                        JSONArray().apply {
                            row.options.forEach { put(JSONArray().put(it.value).put(it.text ?: app.getString(it.label))) }
                        }
                    )
                    row.ask?.let {
                        json.put(
                            "ask",
                            JSONObject().put("value", it.value).put("unless", it.unlessKey).put("nat", it.nat)
                                .put("notPhone", app.getString(it.notPhone))
                        )
                    }
                }
                is Stepper -> {
                    json.put("type", "stepper").put("key", row.key).put("min", row.min).put("max", row.max).put("step", row.step)
                        .put("unit", row.unit)
                    put(json, "label", text(row.label))
                    put(json, "desc", text(row.desc))
                    put(json, "format", text(row.format))
                    put(json, "maxKey", row.maxKey)
                }
                is Buttons -> {
                    json.put("type", "buttons").put("hideWithoutPhone", row.hideWithoutPhone)
                    put(json, "label", text(row.label))
                    put(json, "desc", text(row.desc))
                    put(json, "descKey", row.descKey)
                    put(json, "phoneNote", text(row.phoneNote))
                    json.put(
                        "buttons",
                        JSONArray().apply {
                            row.buttons.forEach { button ->
                                val b = JSONObject().put("text", app.getString(button.text))
                                    .put("outline", button.outline).put("confirmTap", button.confirmTap)
                                put(b, "act", button.act)
                                put(b, "nat", button.nat)
                                put(b, "link", button.link)
                                put(b, "notPhone", text(button.notPhone))
                                put(b, "busy", text(button.busy))
                                put(b)
                            }
                        }
                    )
                }
                is Heading -> {
                    json.put("type", "heading").put("label", app.getString(row.label))
                    put(json, "desc", text(row.desc))
                }
                is Group -> {
                    json.put("type", "group").put("id", row.id).put("label", app.getString(row.label))
                        .put("desc", app.getString(row.desc)).put("summary", app.getString(row.summary))
                        .put("summaryKey", row.summaryKey)
                        .put("rows", JSONArray().apply { row.rows.forEach { put(row(it)) } })
                }
                is Actions -> json.put("type", "actions").put("key", row.key)
                is Items -> {
                    json.put("type", "items").put("data", row.data).put("act", row.act)
                    put(json, "scope", row.scope)
                    put(json, "edit", row.edit)
                    put(json, "empty", text(row.empty))
                    put(json, "listLabel", text(row.listLabel))
                }
                is Toggles -> json.put("type", "toggles").put("data", row.data).put("act", row.act)
                    .put("add", app.getString(row.add))
                is Checks -> {
                    json.put("type", "checks").put("data", row.data).put("act", row.act)
                        .put("label", app.getString(row.label)).put("desc", app.getString(row.desc))
                        .put("button", app.getString(row.button)).put("refresh", app.getString(row.refresh))
                }
            }
            return json
        }

        return JSONArray().apply {
            SettingsSchema.sections(debug).forEach { section ->
                put(
                    JSONObject().put("id", section.id).put("title", app.getString(section.title)).put("plain", section.plain)
                        .put(
                            "cards",
                            JSONArray().apply {
                                section.cards.forEach { card ->
                                    val c = JSONObject().put("rows", JSONArray().apply { card.rows.forEach { put(row(it)) } })
                                    card.id?.let { c.put("id", it) }
                                    if (card.showIf.isNotEmpty()) c.put("showIf", conds(card.showIf))
                                    put(c)
                                }
                            }
                        )
                )
            }
        }
    }

    private fun condition(cond: Cond): JSONObject {
        val json = JSONObject().put("k", cond.key)
        cond.eq?.let { json.put("eq", it) }
        cond.ne?.let { json.put("ne", it) }
        return json
    }
}
