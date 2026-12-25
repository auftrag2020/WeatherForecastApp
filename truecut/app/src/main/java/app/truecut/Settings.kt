package app.truecut

import android.content.Context
import android.content.SharedPreferences
import app.truecut.edit.CodecChoice
import app.truecut.edit.Fidelity
import app.truecut.edit.Project
import app.truecut.edit.projectFromJson
import app.truecut.edit.toJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

data class Settings(
    /** Moves cuts to the nearest point at which the original data can be kept. */
    val snap: Boolean = true,
    val codec: CodecChoice = CodecChoice.SAME,
    val fidelity: Fidelity = Fidelity.HIGH,
    val filePrefix: String = "TrueCut",
)

class SettingsStore(private val prefs: SharedPreferences) {
    private val flow = MutableStateFlow(
        Settings().let { d ->
            Settings(
                prefs.getBoolean("snap", d.snap), named(prefs.getString("codec", null), d.codec), named(prefs.getString("fidelity", null), d.fidelity),
                prefs.getString("filePrefix", null) ?: d.filePrefix,
            )
        },
    )
    val state: StateFlow<Settings> = flow
    val value get() = flow.value

    @Synchronized
    fun update(change: (Settings) -> Settings) {
        val s = change(flow.value)
        prefs.edit().putBoolean("snap", s.snap).putString("codec", s.codec.name).putString("fidelity", s.fidelity.name).putString("filePrefix", s.filePrefix).apply()
        flow.value = s
    }

    private inline fun <reified T : Enum<T>> named(name: String?, default: T) = enumValues<T>().firstOrNull { it.name == name } ?: default

    companion object {
        @Volatile private var store: SettingsStore? = null
        fun get(context: Context) = store ?: synchronized(this) { store ?: SettingsStore(context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)).also { store = it } }
    }
}

/** Projects are small files that point at the videos. The videos themselves are never changed or copied. */
class ProjectStore(private val folder: File) {
    @Synchronized
    fun save(p: Project) {
        folder.mkdirs()
        // Written next to the old file first, so a crash can't leave half a project.
        val new = File(folder, "${p.id}.new")
        new.writeText(p.toJson())
        check(new.renameTo(File(folder, "${p.id}.json"))) { "The project could not be saved" }
    }

    @Synchronized
    fun list(): List<Project> = folder.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        .mapNotNull { try { projectFromJson(it.readText()) } catch (_: Exception) { null } }.sortedByDescending { it.changed }

    @Synchronized
    fun delete(id: Long) { File(folder, "$id.json").delete() }
}
