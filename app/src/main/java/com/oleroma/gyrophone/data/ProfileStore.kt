package com.oleroma.gyrophone.data

import android.content.Context
import android.util.Log
import com.oleroma.gyrophone.core.model.BuiltinProfiles
import com.oleroma.gyrophone.core.model.ButtonLibrary
import com.oleroma.gyrophone.core.model.LibraryButton
import com.oleroma.gyrophone.core.model.MappingPreset
import com.oleroma.gyrophone.core.model.MappingPresets
import com.oleroma.gyrophone.core.model.MappingProfile
import com.oleroma.gyrophone.core.model.MappingProfiles
import com.oleroma.gyrophone.core.model.Profile
import com.oleroma.gyrophone.core.model.ProfileJson
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * User profiles as JSON files in app storage; builtins are always listed after them. Files are
 * read with [ProfileJson.decode] (which migrates files saved before workspaces) and written with
 * [ProfileJson.encode]. A mapping this build cannot read (a newer build's action) is left out
 * ([ProfileJson.decodeLenient]) and the file is copied to "<file>.newer-build.bak" before the first
 * save over it. A file that fails to decode even so is skipped but kept on disk untouched: it is
 * never deleted or overwritten, so a later build can still read it.
 */
class ProfileStore(context: Context) {
    private val dir = File(context.filesDir, "profiles").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("gyrophone", Context.MODE_PRIVATE)

    /** Automatic backups of the saved files ([SettingsBackups]). */
    val backups = SettingsBackups(context.filesDir)

    init {
        // The first start of another build: keep the files as the last one left them, before anything reads or saves them.
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode }.getOrDefault(0L)
        if (prefs.getLong(KEY_BACKUP_VERSION, -1L) != version) {
            backups.take(SettingsBackups.UPDATE)
            prefs.edit().putLong(KEY_BACKUP_VERSION, version).apply()
        }
    }

    /** The file each listed user profile was read from, by profile id. */
    private val files = HashMap<String, File>()

    @Synchronized fun userProfiles(): List<Profile> {
        files.clear()
        val out = ArrayList<Profile>()
        // Newest first, so if two files hold the same id the last saved one wins.
        for (f in dir.listFiles { f -> f.extension == "json" }.orEmpty().sortedByDescending { it.lastModified() }) {
            val read = ProfileJson.decodeLenient(f.readText())
            val p = read?.profile
            if (p == null || isBuiltin(p) || p.id in files) continue
            files[p.id] = f
            if (read.dropped > 0) {
                Log.w(TAG, "${f.name}: left out ${read.dropped} mapping(s) this build cannot read")
                partial += f.path
            }
            out += p
        }
        return out.sortedBy { it.name }
    }

    fun all(): List<Profile> = userProfiles() + BuiltinProfiles.all

    /**
     * Profile [id] read from its own file alone, without reading every other profile (old ones are
     * kept on disk for good), or null when that is not certain to give what [userProfiles] would:
     * the file is missing, unreadable or holds another profile, or a second file for the id
     * ("<name>-2.json", made when the usual name was taken) exists.
     */
    @Synchronized fun readOwnFile(id: String): Profile? {
        val name = fileName(id)
        val base = name.removeSuffix(".json")
        if (dir.list { _, n -> n.startsWith("$base-") && n.endsWith(".json") }.orEmpty().isNotEmpty()) return null
        val f = File(dir, name)
        if (!f.isFile) return null
        val read = ProfileJson.decodeLenient(f.readText()) ?: return null
        val p = read.profile
        if (p.id != id || isBuiltin(p)) return null
        files[id] = f
        if (read.dropped > 0) {
            Log.w(TAG, "${f.name}: left out ${read.dropped} mapping(s) this build cannot read")
            partial += f.path
        }
        return p
    }

    /** Files read with mappings left out ([ProfileJson.decodeLenient]): a copy is kept before the first save over one. */
    private val partial = HashSet<String>()

    @Synchronized fun save(profile: Profile) {
        require(!isBuiltin(profile)) { "builtin profiles are read-only" }
        val file = files[profile.id] ?: freeFile(profile.id).also { files[profile.id] = it }
        if (partial.remove(file.path)) {
            // Saved by a newer build: keep it whole before this one writes over it.
            val bak = File(file.path + ".newer-build.bak")
            if (!bak.exists() && file.exists()) file.copyTo(bak)
        }
        replaceFile(file, ProfileJson.encode(profile))
        backups.takeIfDue()
    }

    /**
     * Writes [text] beside [file], flushes it to the disk and renames it over [file], so a crash
     * or power cut leaves the old file or the new one, never a torn one.
     */
    private fun replaceFile(file: File, text: String) {
        val tmp = File(file.path + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray())
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }

    /** Profiles waiting for [saveLater]'s writer, the newest per id. */
    private val pending = HashMap<String, Profile>()
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "profile-writer") }

    /**
     * Saves [profile] on one background thread, so a caller on the UI thread (a gyro corner tap in
     * touch dispatch) never waits for the disk. Writes run one at a time and each takes the newest
     * profile queued for its id, so an older one never lands after a newer one. Once a profile is
     * saved through here, save it only through here: a direct [save] could be overwritten by an
     * older one still queued.
     */
    fun saveLater(profile: Profile) {
        require(!isBuiltin(profile)) { "builtin profiles are read-only" }
        // A write already queued for this id will pick this newer profile up.
        if (synchronized(pending) { pending.put(profile.id, profile) != null }) return
        writer.execute {
            val newest = synchronized(pending) { pending.remove(profile.id) } ?: return@execute
            try { save(newest) } catch (e: Exception) { Log.w(TAG, "saving profile ${newest.id} failed", e) }
        }
    }

    /** Deletes the file the listed user profile [id] was read from (or saved to); nothing else. */
    @Synchronized fun delete(id: String) {
        files.remove(id)?.delete()
        prefs.edit().remove(KEY_WORKSPACE_PREFIX + id).apply()
    }

    /** The saved active profile id; an id of a builtin that no longer exists means the Default builtin. */
    var activeProfileId: String?
        get() = prefs.getString(KEY_ACTIVE, null)?.let { if (it in BuiltinProfiles.retiredIds) BuiltinProfiles.default.id else it }
        set(value) { prefs.edit().putString(KEY_ACTIVE, value).apply() }

    /** The last active workspace index of profile [id] (0 if none saved; callers clamp it). */
    fun workspaceIndex(id: String): Int = prefs.getInt(KEY_WORKSPACE_PREFIX + id, 0)

    fun setWorkspaceIndex(id: String, index: Int) {
        prefs.edit().putInt(KEY_WORKSPACE_PREFIX + id, index).apply()
    }

    private val mappingFile = File(context.filesDir, "mapping_profiles.json")

    /** The saved mapping profiles; null when none were ever saved, or the file cannot be read (it is then left alone). */
    @Synchronized fun mappingProfiles(): List<MappingProfile>? =
        if (!mappingFile.exists()) null
        else MappingProfiles.decode(mappingFile.readText())

    /** True when a mapping profile file exists, readable or not. */
    fun hasMappingFile(): Boolean = mappingFile.exists()

    /**
     * Keeps a copy of [profile] as it is now in "<file>.<tag>.bak" beside the profiles (not listed
     * as a profile); an existing copy is never overwritten.
     */
    @Synchronized fun backup(profile: Profile, tag: String) {
        val bak = File(dir, fileName(profile.id) + ".$tag.bak")
        if (!bak.exists()) bak.writeText(ProfileJson.encode(profile))
    }

    /** The copy [backup] kept of profile [id] under [tag], or null when there is none (or it cannot be read). */
    @Synchronized fun readBackup(id: String, tag: String): Profile? {
        val bak = File(dir, fileName(id) + ".$tag.bak")
        return if (!bak.exists()) null else runCatching { ProfileJson.decode(bak.readText()) }.getOrNull()
    }

    /** Keeps a copy of the mapping profile file as "mapping_profiles.json.<tag>.bak"; an existing copy is kept. */
    @Synchronized fun backupMappings(tag: String) {
        val bak = File(mappingFile.path + ".$tag.bak")
        if (mappingFile.exists() && !bak.exists()) mappingFile.copyTo(bak)
    }

    private val libraryFile = File(context.filesDir, "button_library.json")

    /**
     * The button library (empty if none saved, or if the file cannot be read). Items this build
     * can't read are left out; saving keeps them in the file.
     */
    @Synchronized fun buttonLibrary(): List<LibraryButton> =
        if (!libraryFile.exists()) emptyList()
        else ButtonLibrary.decodeLenient(libraryFile.readText()).orEmpty()

    /** Saves the button library, keeping what this build can't read ([keptText]). */
    @Synchronized fun saveButtonLibrary(buttons: List<LibraryButton>) {
        val old = keptText(libraryFile) { ButtonLibrary.decodeLenient(it) != null }
        replaceFile(libraryFile, if (old == null) ButtonLibrary.encode(buttons) else ButtonLibrary.encode(buttons, old))
    }

    /** [file]'s text to save over; null without one, or when it is no list ([readable]): it is then kept beside it as ".unreadable.bak". */
    private fun keptText(file: File, readable: (String) -> Boolean): String? {
        if (!file.exists()) return null
        val text = file.readText()
        if (readable(text)) return text
        val bak = File(file.path + ".unreadable.bak")
        if (!bak.exists()) file.copyTo(bak)
        return null
    }

    private val presetFile = File(context.filesDir, "mapping_presets.json")

    /**
     * The chip and card presets of the mapping editor (empty if none saved, or unreadable). Presets
     * this build can't read are left out, as in [buttonLibrary].
     */
    @Synchronized fun mappingPresets(): List<MappingPreset> =
        if (!presetFile.exists()) emptyList()
        else MappingPresets.decodeLenient(presetFile.readText()).orEmpty()

    /** Saves the mapping editor's presets, keeping what this build can't read ([keptText]). */
    @Synchronized fun saveMappingPresets(presets: List<MappingPreset>) {
        val old = keptText(presetFile) { MappingPresets.decodeLenient(it) != null }
        replaceFile(presetFile, if (old == null) MappingPresets.encode(presets) else MappingPresets.encode(presets, old))
    }

    /** True once each workspace holds its own mappings (moved out of the mapping profiles). */
    var ownMappings: Boolean
        get() = prefs.getBoolean(KEY_OWN_MAPPINGS, false)
        set(value) { prefs.edit().putBoolean(KEY_OWN_MAPPINGS, value).apply() }

    /** The one-time reset that came with mapping triggers ([com.oleroma.gyrophone.core.model.TriggerReset]) ran or was not needed. */
    var triggerReset: Boolean
        get() = prefs.getBoolean(KEY_TRIGGER_RESET, false)
        set(value) { prefs.edit().putBoolean(KEY_TRIGGER_RESET, value).apply() }

    /** Which version of the move to mapping profiles last ran (0 = none recorded). */
    var mappingMigration: Int
        get() = prefs.getInt(KEY_MAPPING_MIGRATION, 0)
        set(value) { prefs.edit().putInt(KEY_MAPPING_MIGRATION, value).apply() }

    fun isBuiltin(profile: Profile): Boolean = profile.id.startsWith("builtin.")

    private fun fileName(id: String) = id.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".json"

    /** A file for a profile not read from disk: its usual name, unless that is taken by another (or unreadable) file. */
    private fun freeFile(id: String): File {
        val base = fileName(id).removeSuffix(".json")
        var name = "$base.json"
        var n = 2
        while (File(dir, name).exists()) name = "$base-${n++}.json"
        return File(dir, name)
    }

    companion object {
        private const val TAG = "ProfileStore"
        private const val KEY_ACTIVE = "active_profile"
        private const val KEY_WORKSPACE_PREFIX = "workspace_"
        private const val KEY_MAPPING_MIGRATION = "mapping_migration"
        private const val KEY_OWN_MAPPINGS = "own_mappings"
        private const val KEY_TRIGGER_RESET = "trigger_reset"
        private const val KEY_BACKUP_VERSION = "backup_version"
    }
}
