package com.aurora.launcher

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.Toast

class LauncherProfiles(private val context: Context) {
    companion object {
        private val defaults = listOf("kailash", "family", "guest")
        private val defaultNames = mapOf(
            "kailash" to "Kailash",
            "family" to "Family",
            "guest" to "Guest"
        )
        private const val PREFS = "aurora_profile_preferences"
        private const val KEY_IDS = "profile_ids"
        private const val KEY_ACTIVE = "active_profile"
    }

    private val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    @Volatile var activeId: String
        private set

    init {
        val ids = preferences.getStringSet(KEY_IDS, null)?.toMutableSet() ?: defaults.toMutableSet()
        defaults.forEach { id ->
            ids.add(id)
            if (!preferences.contains(nameKey(id))) {
                preferences.edit().putString(nameKey(id), defaultNames[id]).apply()
            }
        }
        preferences.edit().putStringSet(KEY_IDS, ids).apply()
        activeId = preferences.getString(KEY_ACTIVE, "kailash")?.takeIf { it in ids } ?: "kailash"
        preferences.edit().putString(KEY_ACTIVE, activeId).apply()
    }

    fun name(id: String = activeId): String =
        preferences.getString(nameKey(id), defaultNames[id]) ?: "Profile"

    fun showManager(onChanged: (String) -> Unit) {
        val ids = ids()
        AlertDialog.Builder(context)
            .setTitle("Profiles")
            .setItems(ids.map(::name).toTypedArray()) { _, selected ->
                showActions(ids[selected], onChanged)
            }
            .setNeutralButton("Add Profile") { _, _ -> addProfile(onChanged) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showActions(id: String, onChanged: (String) -> Unit) {
        val actions = if (id in defaults || id == activeId) {
            arrayOf("Switch to Profile", "Rename Profile")
        } else {
            arrayOf("Switch to Profile", "Rename Profile", "Delete Profile")
        }
        AlertDialog.Builder(context)
            .setTitle(name(id))
            .setItems(actions) { _, selected ->
                when (selected) {
                    0 -> switchTo(id, onChanged)
                    1 -> rename(id, onChanged)
                    2 -> delete(id, onChanged)
                }
            }
            .setNegativeButton("Back") { _, _ -> showManager(onChanged) }
            .show()
    }

    private fun addProfile(onChanged: (String) -> Unit) {
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(true)
            hint = "Profile name"
        }
        AlertDialog.Builder(context)
            .setTitle("Add Profile")
            .setView(input)
            .setPositiveButton("Create") { _, _ ->
                val displayName = input.text.toString().trim()
                if (displayName.isBlank()) {
                    Toast.makeText(context, "Profile name cannot be empty", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val id = "custom_${System.currentTimeMillis()}"
                val currentPinned = preferences.getStringSet(pinnedKey(activeId), emptySet()).orEmpty()
                val ids = ids().toMutableSet().apply { add(id) }
                preferences.edit()
                    .putStringSet(KEY_IDS, ids)
                    .putString(nameKey(id), displayName)
                    .putStringSet(pinnedKey(id), currentPinned.toSet())
                    .apply()
                switchTo(id, onChanged)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun rename(id: String, onChanged: (String) -> Unit) {
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(true)
            setText(name(id))
            setSelection(text.length)
        }
        AlertDialog.Builder(context)
            .setTitle("Edit Display Name")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val displayName = input.text.toString().trim()
                if (displayName.isNotBlank()) {
                    preferences.edit().putString(nameKey(id), displayName).apply()
                    if (id == activeId) onChanged(activeId)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun delete(id: String, onChanged: (String) -> Unit) {
        AlertDialog.Builder(context)
            .setTitle("Delete ${name(id)}?")
            .setMessage("Its profile-specific Dock and wallpaper settings will be removed.")
            .setPositiveButton("Delete") { _, _ ->
                val ids = ids().toMutableSet().apply { remove(id) }
                preferences.edit()
                    .putStringSet(KEY_IDS, ids)
                    .remove(nameKey(id))
                    .remove(pinnedKey(id))
                    .remove("profile_${id}_auto_rotate")
                    .apply()
                showManager(onChanged)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun switchTo(id: String, onChanged: (String) -> Unit) {
        if (id == activeId) return
        activeId = id
        preferences.edit().putString(KEY_ACTIVE, id).apply()
        onChanged(id)
    }

    private fun ids(): List<String> {
        val saved = preferences.getStringSet(KEY_IDS, defaults.toSet()).orEmpty()
        return defaults.filter { it in saved } + saved.filterNot { it in defaults }.sorted()
    }

    private fun nameKey(id: String) = "profile_${id}_name"
    fun pinnedKey(id: String = activeId) = "profile_${id}_pinned_apps"
}
