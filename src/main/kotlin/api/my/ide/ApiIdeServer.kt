package api.my.ide

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpHandler
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.Executors

@Service
class ApiIdeServer {

    private val log = Logger.getInstance(ApiIdeServer::class.java)
    private var server: HttpServer? = null
    private var currentPort: Int = -1
    private var currentProject: Project? = null

    @Volatile
    var isRunning: Boolean = false
        private set

    val port: Int get() = currentPort

    fun start(project: Project, port: Int) {
        if (isRunning && currentPort == port) {
            currentProject = project
            return
        }
        stop()
        currentProject = project
        try {
            val s = HttpServer.create(InetSocketAddress("127.0.0.1", port), 0)
            s.executor = Executors.newCachedThreadPool { r ->
                Thread(r, "ApiIdeServer").apply { isDaemon = true }
            }
            s.createContext("/", ApiIdeHttpHandler(this))
            s.start()
            server = s
            currentPort = port
            isRunning = true
            log.info("API My IDE server started at http://localhost:$port/")
        } catch (e: Exception) {
            log.error("Failed to start API My IDE server on port $port", e)
            isRunning = false
            currentPort = -1
        }
    }

    fun stop() {
        server?.stop(0)
        server = null
        isRunning = false
        currentPort = -1
    }

    fun restart(project: Project, port: Int) {
        stop()
        start(project, port)
    }

    fun setProject(project: Project) {
        currentProject = project
    }

    fun resolveProject(): Project? {
        currentProject?.let { if (!it.isDisposed) return it }
        return ProjectManager.getInstance().openProjects.firstOrNull { !it.isDisposed }
    }

    companion object {
        fun getInstance(): ApiIdeServer = service()
    }
}

private class ApiIdeHttpHandler(private val server: ApiIdeServer) : HttpHandler {

    private val log = Logger.getInstance(ApiIdeHttpHandler::class.java)

    override fun handle(exchange: HttpExchange) {
        try {
            val path = exchange.requestURI.path
            val method = exchange.requestMethod.uppercase()

            if (path.isEmpty() || path == "/") {
                val settings = ApiIdeSettings.getInstance()
                val body = buildString {
                    append("API My IDE is running.\n\nRegistered endpoints:\n")
                    if (settings.state.endpoints.isEmpty()) append("  (none)\n")
                    else settings.state.endpoints.forEach {
                        append("  [${it.method}] ${it.path}\n")
                    }
                }
                respond(exchange, 200, body)
                return
            }

            val endpoint = ApiIdeSettings.getInstance().state.endpoints.find { it.path == path }
            if (endpoint == null) {
                respond(exchange, 404, "Endpoint not found: $path")
                return
            }
            if (endpoint.method.uppercase() != method) {
                respond(exchange, 405, "Method not allowed. Endpoint expects ${endpoint.method}")
                return
            }

            val project = server.resolveProject()
            if (project == null) {
                respond(exchange, 503, "No open project")
                return
            }

            executeEndpoint(project, endpoint)
            respond(exchange, endpoint.responseCode, endpoint.responseBody)
        } catch (e: Exception) {
            log.error("Error handling request", e)
            try { respond(exchange, 500, "Internal error: ${e.message}") } catch (_: Exception) {}
        }
    }

    private fun executeEndpoint(project: Project, endpoint: ApiEndpoint) {
        when (endpoint.actionType) {
            ApiActionType.RUNTIME_EXEC, ApiActionType.APPLICATION -> {
                if (endpoint.target.isNotBlank()) {
                    ApplicationManager.getApplication().executeOnPooledThread {
                        try {
                            val cmd = endpoint.target.trim()
                            val isWindows = System.getProperty("os.name").lowercase().contains("win")
                            val parts = if (isWindows) arrayOf("cmd", "/c", cmd)
                            else arrayOf("sh", "-c", cmd)
                            Runtime.getRuntime().exec(parts)
                        } catch (e: Exception) {
                            log.error("Exec failed: ${endpoint.target}", e)
                        }
                    }
                }
            }
            ApiActionType.IDE_ACTION -> {
                val actionId = endpoint.target.trim()
                if (actionId.isNotEmpty()) {
                    ApplicationManager.getApplication().invokeLater {
                        val action = ActionManager.getInstance().getAction(actionId)
                        if (action != null) {
                            val ctx = SimpleDataContext.builder()
                                .add(CommonDataKeys.PROJECT, project)
                                .build()
                            invokeIdeAction(action, ctx)
                        } else {
                            log.warn("IDE action not found: $actionId")
                        }
                    }
                }
            }
            ApiActionType.SCRIPT -> {
                if (endpoint.target.isNotBlank()) {
                    ApplicationManager.getApplication().executeOnPooledThread {
                        try {
                            val isWindows = System.getProperty("os.name").lowercase().contains("win")
                            val suffix = if (isWindows) ".bat" else ".sh"
                            val tmp = File.createTempFile("apiide-", suffix)
                            tmp.writeText(endpoint.target)
                            tmp.deleteOnExit()
                            val parts = if (isWindows) arrayOf("cmd", "/c", tmp.absolutePath)
                            else arrayOf("sh", tmp.absolutePath)
                            Runtime.getRuntime().exec(parts)
                        } catch (e: Exception) {
                            log.error("Script exec failed", e)
                        }
                    }
                }
            }
        }
    }

    private fun invokeIdeAction(action: AnAction, dataContext: DataContext) {
        val presentation = Presentation()
        val event = AnActionEvent.createEvent(
            action, dataContext, presentation,
            ActionPlaces.UNKNOWN, ActionUiKind.NONE, null
        )
        if (event.presentation.isEnabled) action.actionPerformed(event)
    }

    private fun respond(exchange: HttpExchange, code: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
        exchange.sendResponseHeaders(code, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }
}
