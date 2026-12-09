package api.my.ide

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import java.util.UUID

enum class ApiActionType(val displayName: String) {
    RUNTIME_EXEC("Runtime Exec (command)"),
    APPLICATION("Launch Application"),
    IDE_ACTION("IDE Action (by ID)"),
    SCRIPT("Run bat/sh script")
}

data class ApiEndpoint(
    var id: String = UUID.randomUUID().toString(),
    var path: String = "/endpoint",
    var method: String = "GET",
    var actionType: ApiActionType = ApiActionType.RUNTIME_EXEC,
    var target: String = "",
    var responseCode: Int = 200,
    var responseBody: String = "OK"
)

data class ApiSettingsState(
    var port: Int = 19501,
    var endpoints: MutableList<ApiEndpoint> = mutableListOf()
)
@Service
@State(name = "ApiIdeSettings", storages = [Storage("api-ide-settings.xml")])
class ApiIdeSettings : PersistentStateComponent<ApiSettingsState> {

    private var myState = ApiSettingsState()

    // ✅ This is the ONLY getState() — satisfies PersistentStateComponent
    override fun getState(): ApiSettingsState = myState

    override fun loadState(state: ApiSettingsState) {
        myState = state
    }

    // Convenience accessor (no JVM clash — it's `currentState`, not `state`)
    val currentState: ApiSettingsState get() = myState

    private val listeners = mutableListOf<() -> Unit>()

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
    fun notifyChanged() { listeners.toList().forEach { it() } }

    fun setPort(port: Int) {
        myState.port = port
        notifyChanged()
    }

    fun addEndpoint(endpoint: ApiEndpoint) {
        myState.endpoints.add(endpoint)
        notifyChanged()
    }

    fun removeEndpoint(id: String) {
        myState.endpoints.removeIf { it.id == id }
        notifyChanged()
    }

    fun updateEndpoint(id: String, block: (ApiEndpoint) -> Unit) {
        myState.endpoints.find { it.id == id }?.let(block)
        notifyChanged()
    }

    companion object {
        fun getInstance(): ApiIdeSettings = service()
    }
}