package api.my.ide

import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.StartupActivity

class ApiIdeStartupActivity : StartupActivity.DumbAware {
    override fun runActivity(project: Project) {
        val settings = ApiIdeSettings.getInstance()
        val server = ApiIdeServer.getInstance()
        if (!server.isRunning) {
            server.start(project, settings.state.port)
        }
    }
}