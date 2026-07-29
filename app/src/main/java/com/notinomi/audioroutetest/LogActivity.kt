package com.notinomi.audioroutetest

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.notinomi.audioroutetest.databinding.ActivityLogBinding
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LogActivity : AppCompatActivity() {
    private lateinit var binding: ActivityLogBinding
    private val log = AppRuntime.log

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) exportLog(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityLogBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySafeDrawingInsets()

        binding.backButton.setOnClickListener { finish() }
        binding.exportButton.setOnClickListener {
            val timestamp = LocalDateTime.now().format(FILE_TIMESTAMP)
            exportLauncher.launch("notinomi-log-$timestamp.txt")
        }
        binding.copyButton.setOnClickListener {
            val clipboard = getSystemService(ClipboardManager::class.java)
            clipboard.setPrimaryClip(ClipData.newPlainText("NotiNomi 日志", log.text()))
            toast(R.string.log_copied)
        }
        binding.clearButton.setOnClickListener {
            log.clear()
            log.add("SYSTEM", "LOG_CLEARED source=log_screen")
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                log.lines.collect { lines ->
                    binding.logText.text = if (lines.isEmpty()) {
                        getString(R.string.log_empty)
                    } else {
                        lines.joinToString("\n")
                    }
                    binding.logScroll.post {
                        binding.logScroll.fullScroll(android.view.View.FOCUS_DOWN)
                    }
                }
            }
        }
    }

    private fun exportLog(uri: Uri) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use { writer ->
                        writer.appendLine("NotiNomi 1.0 diagnostic log")
                        writer.appendLine("Exported: ${LocalDateTime.now()}")
                        writer.appendLine()
                        writer.append(log.text())
                    } ?: error("Unable to open export destination")
                }
            }
            result.onSuccess {
                log.add("SYSTEM", "LOG_EXPORTED uriScheme=${uri.scheme.orEmpty()}")
                toast(R.string.log_exported)
            }.onFailure {
                log.exception("SYSTEM", "LOG_EXPORT_FAILED", it)
                toast(R.string.log_export_failed)
            }
        }
    }

    private fun toast(resourceId: Int) {
        Toast.makeText(this, resourceId, Toast.LENGTH_LONG).show()
    }

    private companion object {
        val FILE_TIMESTAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    }
}
