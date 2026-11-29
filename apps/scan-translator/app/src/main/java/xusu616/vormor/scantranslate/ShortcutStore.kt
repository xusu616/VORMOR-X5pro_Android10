package xusu616.vormor.scantranslate

import android.content.ComponentName
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class AppShortcut(val id: String, val label: String, val packageName: String,
                       val activityName: String, val iconUri: String = "") {
    fun resolvedActivityName(): String = when {
            activityName.startsWith(".") -> packageName + activityName
            !activityName.contains('.') -> "$packageName.$activityName"
            else -> activityName
        }
    fun component(): ComponentName = ComponentName(packageName, resolvedActivityName())
}

class ShortcutStore(context: Context) {
    private val preferences = context.getSharedPreferences("menu_shortcuts", Context.MODE_PRIVATE)

    fun load(): List<AppShortcut> {
        val items = JSONArray(preferences.getString("items", "[]"))
        return (0 until items.length()).map { index ->
            val value = items.getJSONObject(index)
            AppShortcut(value.getString("id"), value.getString("label"),
                value.getString("package"), value.getString("activity"), value.optString("icon"))
        }
    }

    fun save(shortcut: AppShortcut) {
        require(shortcut.label.isNotBlank() && shortcut.packageName.isNotBlank() && shortcut.activityName.isNotBlank())
        val items = load().toMutableList()
        val index = items.indexOfFirst { it.id == shortcut.id }
        if (index < 0) items.add(shortcut) else items[index] = shortcut
        write(items)
    }

    fun remove(id: String) = write(load().filterNot { it.id == id })

    fun ownedIconGrants(): Set<String> = preferences.getStringSet("owned_icon_grants", emptySet())!!.toSet()

    fun rememberIconGrant(uri: String) = writeIconGrants(ownedIconGrants() + uri)

    fun forgetIconGrant(uri: String) = writeIconGrants(ownedIconGrants() - uri)

    private fun writeIconGrants(uris: Set<String>) {
        check(preferences.edit().putStringSet("owned_icon_grants", uris).commit()) { "无法保存图标授权记录" }
    }

    private fun write(items: List<AppShortcut>) {
        val json = JSONArray()
        items.forEach { item -> json.put(JSONObject().put("id", item.id).put("label", item.label)
            .put("package", item.packageName).put("activity", item.activityName).put("icon", item.iconUri)) }
        check(preferences.edit().putString("items", json.toString()).commit()) { "无法保存菜单快捷方式" }
    }
}
