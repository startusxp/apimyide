package api.my.ide

import api.my.ide.ApiActionType
import api.my.ide.ApiEndpoint
import api.my.ide.ApiIdeServer
import api.my.ide.ApiIdeSettings
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.Rectangle
import java.net.HttpURLConnection
import java.net.URL
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.DefaultListCellRenderer
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTabbedPane
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.JViewport
import javax.swing.ListSelectionModel
import javax.swing.Scrollable
import javax.swing.SwingConstants
import javax.swing.SwingUtilities

class ApiIdeToolWindowFactory : ToolWindowFactory {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = ApiIdePanel(project)
        val scroll = JBScrollPane(panel).apply {
            border = BorderFactory.createEmptyBorder()
            verticalScrollBar.unitIncrement = 16
            horizontalScrollBar.unitIncrement = 16
        }
        val content = ContentFactory.getInstance().createContent(scroll, "API My IDE", false)
        Disposer.register(content, panel)
        toolWindow.contentManager.addContent(content)
    }
}

class ApiIdePanel(private val project: Project) :
    JPanel(GridBagLayout()), Disposable, Scrollable {

    private val settings get() = ApiIdeSettings.getInstance()
    private val server get() = ApiIdeServer.getInstance()

    private val endpointListModel = DefaultListModel<ApiEndpoint>()
    private lateinit var endpointList: JList<ApiEndpoint>
    private var selectedEndpointId: String? = null
    @Volatile private var suppressSelectionEvents = false

    private lateinit var serverInfoLabel: JLabel
    private lateinit var toggleBtn: JButton
    private lateinit var statusLabel: JLabel
    private lateinit var editScroll: JBScrollPane

    private val listener: () -> Unit = { SwingUtilities.invokeLater { refresh() } }

    init {
        minimumSize = Dimension(1000, 700)
        preferredSize = Dimension(1200, 900)
        border = JBUI.Borders.empty(6)

        server.setProject(project)
        if (!server.isRunning) server.start(project, settings.currentState.port)

        val gbc = GridBagConstraints().apply {
            fill = GridBagConstraints.BOTH
            insets = Insets(4, 4, 4, 4)
        }

        gbc.gridx = 0; gbc.gridy = 0; gbc.weightx = 0.35; gbc.weighty = 0.35
        add(buildServerCard(), gbc)

        gbc.gridx = 1; gbc.gridy = 0; gbc.weightx = 0.65; gbc.weighty = 0.35
        add(buildCreateCard(), gbc)

        gbc.gridx = 0; gbc.gridy = 1; gbc.weightx = 0.35; gbc.weighty = 0.65
        add(buildEndpointsCard(), gbc)

        gbc.gridx = 1; gbc.gridy = 1; gbc.weightx = 0.65; gbc.weighty = 0.65
        editScroll = JBScrollPane().apply {
            border = BorderFactory.createTitledBorder("Edit endpoint")
            verticalScrollBar.unitIncrement = 16
        }
        add(editScroll, gbc)

        statusLabel = JLabel(" ").apply {
            foreground = JBColor.GRAY
            font = font.deriveFont(font.size - 1f)
        }
        gbc.gridx = 0; gbc.gridy = 2; gbc.gridwidth = 2
        gbc.weightx = 1.0; gbc.weighty = 0.0
        gbc.fill = GridBagConstraints.HORIZONTAL
        add(statusLabel, gbc)

        settings.addListener(listener)
        refresh()
    }

    override fun dispose() {
        settings.removeListener(listener)
    }

    // ----- Scrollable ---------------------------------------------------
    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
    override fun getScrollableUnitIncrement(visibleRect: Rectangle, orientation: Int, direction: Int) = 16
    override fun getScrollableBlockIncrement(visibleRect: Rectangle, orientation: Int, direction: Int) =
        if (orientation == SwingConstants.VERTICAL) visibleRect.height / 2 else visibleRect.width / 2
    override fun getScrollableTracksViewportWidth(): Boolean {
        val vp = parent as? JViewport ?: return true
        return vp.width >= minimumSize.width
    }
    override fun getScrollableTracksViewportHeight(): Boolean {
        val vp = parent as? JViewport ?: return true
        return vp.height >= minimumSize.height
    }

    // ===================================================================
    //  ① Server card
    // ===================================================================
    private fun buildServerCard(): JComponent {
        val card = card("Server")

        serverInfoLabel = JLabel("").apply { font = font.deriveFont(Font.BOLD) }

        val portField = JTextField(settings.currentState.port.toString(), 6)
        val applyBtn = JButton("Apply port").apply {
            addActionListener {
                val p = portField.text.trim().toIntOrNull()
                if (p == null || p !in 1..65535) { setStatus("Invalid port", true); return@addActionListener }
                server.restart(project, p)
                settings.setPort(p)
                setStatus("Server restarted on port $p")
            }
        }
        toggleBtn = JButton(if (server.isRunning) "Stop" else "Start").apply {
            addActionListener {
                if (server.isRunning) { server.stop(); setStatus("Server stopped") }
                else { server.start(project, settings.currentState.port); setStatus("Server started") }
                refresh()
            }
        }

        val portRow = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
            alignmentX = Component.LEFT_ALIGNMENT
            add(JLabel("Port:")); add(portField); add(applyBtn); add(toggleBtn)
            add(Box.createHorizontalGlue())
        }

        val body = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = JBUI.Borders.empty(6)
            add(serverInfoLabel)
            add(Box.createVerticalStrut(8))
            add(portRow)
        }
        card.add(body, BorderLayout.CENTER)
        return card
    }

    // ===================================================================
    //  ② Endpoints list card
    // ===================================================================
    private fun buildEndpointsCard(): JComponent {
        val card = card("Endpoints")

        endpointList = JList(endpointListModel).apply {
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            cellRenderer = object : DefaultListCellRenderer() {
                override fun getListCellRendererComponent(
                    list: JList<*>?, value: Any?, index: Int, isSelected: Boolean, cellHasFocus: Boolean,
                ): Component {
                    val lbl = super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus) as JLabel
                    if (value is ApiEndpoint) lbl.text = "[${value.method}]  ${value.path}"
                    return lbl
                }
            }
            addListSelectionListener { e ->
                if (suppressSelectionEvents || e.valueIsAdjusting) return@addListSelectionListener
                selectedEndpointId = selectedValue?.id
                refreshEditSection()
            }
        }

        val addBtn = JButton("Add new").apply {
            addActionListener {
                var candidate = "/endpoint"; var i = 1
                while (settings.currentState.endpoints.any { it.path == candidate }) candidate = "/endpoint${i++}"
                val ep = ApiEndpoint(path = candidate)
                settings.addEndpoint(ep)
                selectedEndpointId = ep.id
                setStatus("Added $candidate")
            }
        }
        val delBtn = JButton("Delete").apply {
            addActionListener {
                val id = selectedEndpointId ?: return@addActionListener
                val removed = settings.currentState.endpoints.find { it.id == id }
                settings.removeEndpoint(id)
                selectedEndpointId = null
                setStatus("Deleted ${removed?.path ?: id}")
            }
        }

        val buttons = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
            add(addBtn); add(delBtn); add(Box.createHorizontalGlue())
        }

        card.add(JBScrollPane(endpointList).apply {
            border = JBUI.Borders.empty(6)
            verticalScrollBar.unitIncrement = 16
        }, BorderLayout.CENTER)
        card.add(buttons, BorderLayout.SOUTH)
        return card
    }

    // ===================================================================
    //  ③ Create endpoint card
    // ===================================================================
    private fun buildCreateCard(): JComponent {
        val card = card("Create endpoint")

        val pathField = JTextField("", 18)
        val methodBox = JComboBox(arrayOf("GET", "POST", "PUT", "DELETE", "PATCH"))
        val typeBox = JComboBox(ApiActionType.values()).apply { renderer = actionTypeRenderer() }
        val targetLabel = JLabel(targetLabelFor(ApiActionType.RUNTIME_EXEC))
        val targetArea = JTextArea(1, 30).apply {
            font = Font("Monospaced", Font.PLAIN, 12)
            lineWrap = true
        }
        val targetScroll = JBScrollPane(targetArea).apply {
            preferredSize = Dimension(0, 30)
            minimumSize = Dimension(0, 30)
            verticalScrollBar.unitIncrement = 16
        }
        val codeField = JTextField("200", 4)
        val bodyField = JTextField("OK", 18)

        fun resizeTarget() {
            val type = typeBox.selectedItem as ApiActionType
            targetLabel.text = targetLabelFor(type)
            if (type == ApiActionType.SCRIPT) {
                targetArea.rows = 8
                targetArea.lineWrap = false
                targetScroll.preferredSize = Dimension(0, 160)
                targetScroll.minimumSize = Dimension(0, 160)
            } else {
                targetArea.rows = 1
                targetArea.lineWrap = true
                targetScroll.preferredSize = Dimension(0, 30)
                targetScroll.minimumSize = Dimension(0, 30)
            }
            targetScroll.revalidate()
        }
        resizeTarget()
        typeBox.addActionListener { resizeTarget() }

        val targetRow = JPanel(BorderLayout(6, 0)).apply {
            alignmentX = Component.LEFT_ALIGNMENT
            add(targetLabel, BorderLayout.WEST)
            add(targetScroll, BorderLayout.CENTER)
        }

        val createBtn = JButton("Create endpoint").apply {
            addActionListener {
                val p = pathField.text.trim()
                if (!p.startsWith("/") || p.length < 2) { setStatus("Path must start with /", true); return@addActionListener }
                if (settings.currentState.endpoints.any { it.path == p }) {
                    setStatus("Path $p already exists", true); return@addActionListener
                }
                val ep = ApiEndpoint(
                    path = p,
                    method = methodBox.selectedItem as String,
                    actionType = typeBox.selectedItem as ApiActionType,
                    target = targetArea.text,
                    responseCode = codeField.text.trim().toIntOrNull() ?: 200,
                    responseBody = bodyField.text
                )
                settings.addEndpoint(ep)
                selectedEndpointId = ep.id
                setStatus("Created $p")
                pathField.text = ""; targetArea.text = ""
            }
        }

        val inner = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = JBUI.Borders.empty(6)
            add(row(JLabel("Path:"), pathField, JLabel("Method:"), methodBox))
            add(Box.createVerticalStrut(4))
            add(row(JLabel("Action type:"), typeBox))
            add(Box.createVerticalStrut(4))
            add(targetRow)
            add(Box.createVerticalStrut(4))
            add(row(JLabel("Response:"), codeField, JLabel("Body:"), bodyField))
            add(Box.createVerticalStrut(6))
            add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
                alignmentX = Component.LEFT_ALIGNMENT
                add(createBtn); add(Box.createHorizontalGlue())
            })
        }

        card.add(JBScrollPane(inner).apply {
            border = BorderFactory.createEmptyBorder()
            verticalScrollBar.unitIncrement = 16
        }, BorderLayout.CENTER)
        return card
    }

    // ===================================================================
    //  ④ Edit endpoint — the big one
    // ===================================================================
    private fun refreshEditSection() {
        if (!::editScroll.isInitialized) return
        val endpoint = selectedEndpointId?.let { id ->
            settings.currentState.endpoints.find { it.id == id }
        }
        if (endpoint == null) {
            editScroll.setViewportView(JLabel("Select an endpoint on the left to edit it.").apply {
                foreground = JBColor.GRAY
                border = JBUI.Borders.empty(12)
            })
        } else {
            editScroll.setViewportView(buildEndpointEditor(endpoint))
        }
    }

    private fun buildEndpointEditor(endpoint: ApiEndpoint): JComponent {
        val pathField = JTextField(endpoint.path, 18)
        val methodBox = JComboBox(arrayOf("GET", "POST", "PUT", "DELETE", "PATCH")).apply {
            selectedItem = endpoint.method
        }
        val typeBox = JComboBox(ApiActionType.values()).apply {
            selectedItem = endpoint.actionType
            renderer = actionTypeRenderer()
        }
        val codeField = JTextField(endpoint.responseCode.toString(), 4)
        val bodyField = JTextField(endpoint.responseBody, 18)

        val targetLabel = JLabel(targetLabelFor(endpoint.actionType))
        val targetArea = JTextArea(endpoint.target, 1, 40).apply {
            font = Font("Monospaced", Font.PLAIN, 12)
            lineWrap = true
        }
        val targetScroll = JBScrollPane(targetArea).apply {
            preferredSize = Dimension(0, 30)
            minimumSize = Dimension(0, 30)
            verticalScrollBar.unitIncrement = 16
        }

        // resize target area based on action type
        fun resizeTarget() {
            val type = typeBox.selectedItem as ApiActionType
            targetLabel.text = targetLabelFor(type)
            if (type == ApiActionType.SCRIPT) {
                targetArea.rows = 12
                targetArea.lineWrap = false
                targetScroll.preferredSize = Dimension(0, 240)
                targetScroll.minimumSize = Dimension(0, 240)
            } else {
                targetArea.rows = 1
                targetArea.lineWrap = true
                targetScroll.preferredSize = Dimension(0, 30)
                targetScroll.minimumSize = Dimension(0, 30)
            }
            targetScroll.revalidate()
        }
        resizeTarget()
        typeBox.addActionListener { resizeTarget() }

        val saveBtn = JButton("Save changes").apply {
            addActionListener {
                val p = pathField.text.trim()
                if (!p.startsWith("/") || p.length < 2) { setStatus("Path must start with /", true); return@addActionListener }
                if (settings.currentState.endpoints.any { it.id != endpoint.id && it.path == p }) {
                    setStatus("Path $p already exists", true); return@addActionListener
                }
                settings.updateEndpoint(endpoint.id) {
                    it.path = p
                    it.method = methodBox.selectedItem as String
                    it.actionType = typeBox.selectedItem as ApiActionType
                    it.target = targetArea.text
                    it.responseCode = codeField.text.trim().toIntOrNull() ?: 200
                    it.responseBody = bodyField.text
                }
                setStatus("Saved $p")
            }
        }

        val targetRow = JPanel(BorderLayout(6, 0)).apply {
            alignmentX = Component.LEFT_ALIGNMENT
            add(targetLabel, BorderLayout.WEST)
            add(targetScroll, BorderLayout.CENTER)
        }

        val fields = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            add(row(JLabel("Path:"), pathField, JLabel("Method:"), methodBox))
            add(Box.createVerticalStrut(4))
            add(row(JLabel("Action type:"), typeBox))
            add(Box.createVerticalStrut(4))
            add(targetRow)
            add(Box.createVerticalStrut(4))
            add(row(JLabel("Response:"), codeField, JLabel("Body:"), bodyField))
            add(Box.createVerticalStrut(6))
            add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
                alignmentX = Component.LEFT_ALIGNMENT
                add(saveBtn); add(Box.createHorizontalGlue())
            })
        }

        val root = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = JBUI.Borders.empty(6)
            add(fields)
            add(Box.createVerticalStrut(10))
            add(buildTestArea(endpoint))
        }
        return root
    }

    // ===================================================================
    //  Test request area (form + raw)
    // ===================================================================
    private fun buildTestArea(endpoint: ApiEndpoint): JComponent {
        val responseArea = JTextArea(6, 40).apply {
            isEditable = false
            font = Font("Monospaced", Font.PLAIN, 12)
        }
        val responseScroll = JBScrollPane(responseArea).apply {
            preferredSize = Dimension(0, 120)
            minimumSize = Dimension(0, 120)
            border = BorderFactory.createTitledBorder("Response")
        }

        fun send(method: String, path: String, body: String?) {
            ApplicationManager.getApplication().executeOnPooledThread {
                val result = try {
                    val url = "http://localhost:${server.port}$path"
                    val conn = URL(url).openConnection() as HttpURLConnection
                    conn.requestMethod = method
                    conn.connectTimeout = 5000
                    conn.readTimeout = 10000
                    if (body != null && method in listOf("POST", "PUT", "PATCH")) {
                        conn.doOutput = true
                        conn.setRequestProperty("Content-Type", "text/plain")
                        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val resp = stream?.bufferedReader()?.use { it.readText() } ?: ""
                    "HTTP $code\n\n$resp"
                } catch (e: Exception) {
                    "Error: ${e.message}"
                }
                SwingUtilities.invokeLater { responseArea.text = result }
            }
        }

        // ---- Form tab ----
        val formMethod = JComboBox(arrayOf("GET", "POST", "PUT", "DELETE", "PATCH")).apply {
            selectedItem = endpoint.method
        }
        val formPath = JTextField(endpoint.path, 20)
        val formBody = JTextArea(5, 40).apply { font = Font("Monospaced", Font.PLAIN, 12) }
        val formBodyScroll = JBScrollPane(formBody).apply {
            preferredSize = Dimension(0, 100)
            minimumSize = Dimension(0, 100)
            border = BorderFactory.createTitledBorder("Body (POST/PUT/PATCH)")
        }
        formBody.isEnabled = formMethod.selectedItem != "GET"
        formMethod.addActionListener { formBody.isEnabled = formMethod.selectedItem != "GET" }

        val formSend = JButton("Send").apply {
            addActionListener {
                val body = formBody.text.takeIf { it.isNotBlank() }
                send(formMethod.selectedItem as String, formPath.text.trim(), body)
            }
        }

        val formPanel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = JBUI.Borders.empty(4)
            add(row(JLabel("Method:"), formMethod, JLabel("Path:"), formPath))
            add(Box.createVerticalStrut(4))
            add(formBodyScroll)
            add(Box.createVerticalStrut(4))
            add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
                alignmentX = Component.LEFT_ALIGNMENT
                add(formSend); add(Box.createHorizontalGlue())
            })
        }

        // ---- Raw tab ----
        val rawDefault = "${endpoint.method} ${endpoint.path} HTTP/1.1\nHost: localhost:${server.port}\n\n"
        val rawArea = JTextArea(rawDefault, 10, 40).apply { font = Font("Monospaced", Font.PLAIN, 12) }
        val rawSend = JButton("Send raw").apply {
            addActionListener {
                val lines = rawArea.text.replace("\r\n", "\n").split("\n")
                val first = lines.firstOrNull()?.trim().orEmpty()
                val parts = first.split(Regex("\\s+"))
                if (parts.size < 2) { responseArea.text = "Invalid request line: $first"; return@addActionListener }
                val m = parts[0].uppercase(); val p = parts[1]
                val blankIdx = lines.indexOfFirst { it.isBlank() }
                val b = if (blankIdx >= 0 && blankIdx < lines.size - 1)
                    lines.subList(blankIdx + 1, lines.size).joinToString("\n") else ""
                send(m, p, b.takeIf { it.isNotBlank() })
            }
        }
        val rawPanel = JPanel(BorderLayout(0, 4)).apply {
            border = JBUI.Borders.empty(4)
            add(JBScrollPane(rawArea).apply {
                preferredSize = Dimension(0, 180)
                minimumSize = Dimension(0, 180)
                verticalScrollBar.unitIncrement = 16
            }, BorderLayout.CENTER)
            add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
                add(rawSend); add(Box.createHorizontalGlue())
            }, BorderLayout.SOUTH)
        }

        val tabs = JTabbedPane().apply {
            addTab("Form", formPanel)
            addTab("Raw", rawPanel)
        }

        return JPanel(BorderLayout(0, 6)).apply {
            alignmentX = Component.LEFT_ALIGNMENT
            border = BorderFactory.createTitledBorder("Test request")
            add(tabs, BorderLayout.CENTER)
            add(responseScroll, BorderLayout.SOUTH)
        }
    }

    // ===================================================================
    //  Refresh / state
    // ===================================================================
    private fun refresh() {
        suppressSelectionEvents = true
        try {
            val prevId = selectedEndpointId
            endpointListModel.clear()
            settings.currentState.endpoints.forEach { endpointListModel.addElement(it) }
            if (prevId != null) {
                val idx = (0 until endpointListModel.size()).firstOrNull {
                    endpointListModel.getElementAt(it).id == prevId
                }
                if (idx != null) endpointList.setSelectedIndex(idx) else selectedEndpointId = null
            }
        } finally {
            suppressSelectionEvents = false
        }

        serverInfoLabel.text = if (server.isRunning)
            "Running at http://localhost:${server.port}/"
        else "Server not running"
        if (::toggleBtn.isInitialized) toggleBtn.text = if (server.isRunning) "Stop" else "Start"

        refreshEditSection()
        revalidate(); repaint()
    }

    private fun setStatus(text: String, isError: Boolean = false) {
        statusLabel.text = text
        statusLabel.foreground = if (isError) JBColor.RED else JBColor.GRAY
    }

    // ===================================================================
    //  Helpers
    // ===================================================================
    private fun card(title: String): JPanel = JPanel(BorderLayout()).apply {
        border = BorderFactory.createTitledBorder(title)
    }

    private fun row(vararg comps: JComponent): JPanel = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
        alignmentX = Component.LEFT_ALIGNMENT
        comps.forEach { add(it) }
        add(Box.createHorizontalGlue())
    }

    private fun actionTypeRenderer() = object : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>?, value: Any?, index: Int, isSelected: Boolean, cellHasFocus: Boolean,
        ): Component {
            val lbl = super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus) as JLabel
            if (value is ApiActionType) lbl.text = value.displayName
            return lbl
        }
    }

    private fun targetLabelFor(type: ApiActionType): String = when (type) {
        ApiActionType.RUNTIME_EXEC -> "Command:"
        ApiActionType.APPLICATION -> "Application:"
        ApiActionType.IDE_ACTION -> "Action ID:"
        ApiActionType.SCRIPT -> "Script:"
    }
}