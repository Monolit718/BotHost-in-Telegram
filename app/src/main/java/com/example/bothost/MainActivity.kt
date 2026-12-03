package com.example.bothost

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

class MainActivity : AppCompatActivity() {

    private lateinit var etToken: EditText
    private lateinit var tvLog: TextView
    private lateinit var scrollView: ScrollView

    private val pickZip = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) Thread { unzip(uri) }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etToken = findViewById(R.id.etToken)
        tvLog = findViewById(R.id.tvLog)
        scrollView = findViewById(R.id.scrollView)

        val prefs = getSharedPreferences("p", 0)
        etToken.setText(prefs.getString("token", ""))
        BotService.logCallback = { msg -> runOnUiThread { appendLog(msg) } }

        findViewById<Button>(R.id.btnPickZip).setOnClickListener { pickZip.launch("application/zip") }

        findViewById<Button>(R.id.btnStart).setOnClickListener {
            val token = etToken.text.toString().trim()
            if (token.isEmpty()) { toast("Введите токен"); return@setOnClickListener }
            prefs.edit().putString("token", token).apply()

            if (Build.VERSION.SDK_INT >= 33)
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)

            val pm = getSystemService(POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                        .setData(Uri.parse("package:$packageName")))
                } catch (_: Exception) {}
            }

            startForegroundService(Intent(this, BotService::class.java).putExtra("token", token))
        }

        findViewById<Button>(R.id.btnStop).setOnClickListener {
            stopService(Intent(this, BotService::class.java))
            appendLog("Сервис остановлен")
        }

        appendLog("Готов. Выберите ZIP-архив и запустите.")
    }

    private fun appendLog(msg: String) {
        tvLog.append("$msg\n")
        scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    private fun unzip(uri: Uri) {
        try {
            val dir = File(filesDir, "bot_web")
            dir.deleteRecursively()
            dir.mkdirs()
            contentResolver.openInputStream(uri)!!.use { input ->
                ZipInputStream(input).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val f = File(dir, entry.name)
                        if (!f.canonicalPath.startsWith(dir.canonicalPath + File.separator))
                            throw SecurityException("Недопустимый путь: ${entry.name}")
                        if (entry.isDirectory) f.mkdirs() else {
                            f.parentFile?.mkdirs()
                            FileOutputStream(f).use { zis.copyTo(it) }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
            runOnUiThread { appendLog("Архив распакован в ${dir.absolutePath}") }
        } catch (e: Exception) {
            runOnUiThread { appendLog("Ошибка ZIP: ${e.message}") }
        }
    }
}
