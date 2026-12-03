package com.example.bothost

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class BotService : Service() {

    companion object {
        var logCallback: ((String) -> Unit)? = null
        private const val CHANNEL = "bot_host"
    }

    @Volatile private var running = true
    private var server: NanoHTTPD? = null

    private fun log(msg: String) = logCallback?.invoke(msg)

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(
                    NotificationChannel(CHANNEL, "Bot Host", NotificationManager.IMPORTANCE_LOW)
                )
        }
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("Хост-сервер бота запущен")
            .setContentText("Веб-сервер и Telegram-бот работают")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        startForeground(1, notif)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val t = intent?.getStringExtra("token") ?: return START_NOT_STICKY
        if (server != null) { log("Сервис уже запущен"); return START_STICKY }

        val dir = File(filesDir, "bot_web").apply { mkdirs() }

        server = object : NanoHTTPD(8080) {
            override fun serve(session: IHTTPSession): Response {
                val raw = if (session.uri == "/") "/index.html" else session.uri
                val safe = raw.replace("..", "").trimStart('/')
                val file = File(dir, safe)
                if (!file.isFile)
                    return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "404")
                val mime = when {
                    file.name.endsWith(".html", true) -> "text/html; charset=utf-8"
                    file.name.endsWith(".css", true)  -> "text/css"
                    file.name.endsWith(".js", true)   -> "application/javascript"
                    file.name.endsWith(".json", true) -> "application/json"
                    file.name.endsWith(".png", true)  -> "image/png"
                    file.name.endsWith(".jpg", true) || file.name.endsWith(".jpeg", true) -> "image/jpeg"
                    file.name.endsWith(".svg", true)  -> "image/svg+xml"
                    else -> "application/octet-stream"
                }
                return newChunkedResponse(Response.Status.OK, mime, FileInputStream(file))
            }
        }
        try {
            server?.start()
            log("Веб-сервер: http://127.0.0.1:8080")
        } catch (e: Exception) {
            log("Ошибка веб-сервера: ${e.message}")
        }

        Thread {
            var offset = 0L
            log("Telegram-бот запущен")
            while (running) {
                try {
                    val url = URL("https://api.telegram.org/bot$t/getUpdates?offset=$offset&timeout=30")
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        connectTimeout = 35000; readTimeout = 35000
                    }
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()

                    val updates = JSONObject(body).optJSONArray("result") ?: continue
                    for (i in 0 until updates.length()) {
                        val upd = updates.getJSONObject(i)
                        offset = upd.getLong("update_id") + 1
                        val msg = upd.optJSONObject("message") ?: continue
                        val chatId = msg.getJSONObject("chat").getLong("id")
                        val text = msg.optString("text")
                        val reply = when (text) {
                            "/start" -> "Привет! Команды: /battery — заряд батареи."
                            "/battery" -> {
                                val bm = getSystemService(BATTERY_SERVICE) as BatteryManager
                                "Батарея: ${bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)}%"
                            }
                            else -> null
                        }
                        if (reply != null) sendMessage(t, chatId, reply)
                    }
                } catch (e: Exception) {
                    log("Polling: ${e.message}")
                    Thread.sleep(3000)
                }
            }
        }.start()

        return START_STICKY
    }

    private fun sendMessage(token: String, chatId: Long, text: String) {
        try {
            val conn = URL("https://api.telegram.org/bot$token/sendMessage")
                .openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            val body = "chat_id=$chatId&text=${URLEncoder.encode(text, "UTF-8")}"
            conn.outputStream.use { it.write(body.toByteArray()) }
            conn.responseCode
            conn.disconnect()
        } catch (e: Exception) { log("send: ${e.message}") }
    }

    override fun onDestroy() {
        running = false
        server?.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
