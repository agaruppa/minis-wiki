package io.github.agaruppa.miniswiki.mcp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import io.github.agaruppa.miniswiki.App
import io.github.agaruppa.miniswiki.R
import io.github.agaruppa.miniswiki.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class WikiMcpService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var server: WikiMcpServer? = null
    @Volatile private var currentToken: String = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopServer()
            stopSelf()
            return START_NOT_STICKY
        }

        serviceScope.launch {
            val app = application as App
            val cfg = app.settings.config.first()
            currentToken = app.settings.ensureMcpToken()
            startForegroundWithNotice(cfg.mcpPort)
            restartServer(app, cfg.mcpPort)
        }
        return START_STICKY
    }

    private fun restartServer(app: App, port: Int) {
        server?.stop()
        val handler = WikiMcpHandler(
            context = app,
            settings = app.settings,
            library = app.zimLibrary,
            translator = app.translator,
            modelDownloader = app.modelDownloader,
        )
        val srv = WikiMcpServer(
            port = port,
            tokenProvider = { currentToken },
            handler = handler,
        )
        srv.start()
            .onSuccess {
                server = srv
                _runningPort.value = port
                _lastError.value = null
            }
            .onFailure { err ->
                server = null
                _runningPort.value = null
                _lastError.value = err.message ?: "Не удалось запустить MCP на порту $port"
            }
    }

    private fun stopServer() {
        server?.stop()
        server = null
        _runningPort.value = null
    }

    override fun onDestroy() {
        stopServer()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startForegroundWithNotice(port: Int) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Minis Wiki MCP",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Локальный MCP-сервер для AI-агентов"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_widget_search)
            .setContentTitle("Minis Wiki MCP активен")
            .setContentText("http://127.0.0.1:$port/mcp")
            .setOngoing(true)
            .setContentIntent(pi)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "minis_wiki_mcp"
        private const val NOTIFICATION_ID = 8798
        const val ACTION_START = "io.github.agaruppa.miniswiki.MCP_START"
        const val ACTION_STOP = "io.github.agaruppa.miniswiki.MCP_STOP"

        private val _runningPort = MutableStateFlow<Int?>(null)
        val runningPort: StateFlow<Int?> = _runningPort.asStateFlow()

        private val _lastError = MutableStateFlow<String?>(null)
        val lastError: StateFlow<String?> = _lastError.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, WikiMcpService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WikiMcpService::class.java))
            _runningPort.value = null
        }
    }
}
