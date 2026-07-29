package com.notinomi.audioroutetest

import android.os.Bundle
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.notinomi.audioroutetest.databinding.ActivityAiSettingsBinding
import kotlinx.coroutines.launch

class AiSettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityAiSettingsBinding
    private lateinit var settings: DeepSeekSettings
    private var rendering = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityAiSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySafeDrawingInsets()
        settings = DeepSeekSettings(applicationContext)
        binding.backButton.setOnClickListener { finish() }
        binding.aiSwitch.setOnCheckedChangeListener { _, checked ->
            if (rendering) return@setOnCheckedChangeListener
            if (checked) {
                AlertDialog.Builder(this)
                    .setTitle(R.string.ai_consent_title)
                    .setMessage(R.string.ai_consent_message)
                    .setNegativeButton(android.R.string.cancel) { _, _ -> render() }
                    .setPositiveButton(R.string.ai_consent_confirm) { _, _ ->
                        settings.setEnabled(true)
                        AppRuntime.log.add("AI", "AI_SUMMARY_ENABLED value=true")
                        render()
                    }
                    .show()
            } else {
                settings.setEnabled(false)
                AppRuntime.log.add("AI", "AI_SUMMARY_ENABLED value=false")
                render()
            }
        }
        binding.saveKeyButton.setOnClickListener {
            val key = binding.apiKeyInput.text?.toString().orEmpty().trim()
            if (key.isBlank()) {
                toast(R.string.ai_key_required)
            } else {
                settings.saveApiKey(key)
                binding.apiKeyInput.text?.clear()
                AppRuntime.log.add("AI", "API_KEY_CONFIGURED value=true")
                toast(R.string.ai_key_saved)
                render()
            }
        }
        binding.deleteKeyButton.setOnClickListener {
            settings.deleteApiKey()
            binding.apiKeyInput.text?.clear()
            AppRuntime.log.add("AI", "API_KEY_CONFIGURED value=false")
            render()
        }
        binding.testConnectionButton.setOnClickListener { testConnection() }
        binding.thresholdSeek.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    seekBar: SeekBar?,
                    progress: Int,
                    fromUser: Boolean,
                ) {
                    binding.thresholdValue.text =
                        getString(R.string.ai_threshold_value, progress)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    settings.setLongMessageThreshold(binding.thresholdSeek.progress)
                    AppRuntime.log.add(
                        "AI",
                        "LONG_MESSAGE_THRESHOLD value=${binding.thresholdSeek.progress}",
                    )
                }
            },
        )
        render()
    }

    private fun testConnection() {
        val entered = binding.apiKeyInput.text?.toString().orEmpty().trim()
        val key = entered.ifBlank { settings.readApiKey().orEmpty() }
        if (key.isBlank()) {
            toast(R.string.ai_key_required)
            return
        }
        binding.testConnectionButton.isEnabled = false
        binding.keyStatusText.setText(R.string.ai_testing)
        lifecycleScope.launch {
            val result = DeepSeekClient().verify(key)
            binding.testConnectionButton.isEnabled = true
            binding.keyStatusText.setText(
                if (result.isSuccess) R.string.ai_test_success else R.string.ai_test_failed,
            )
            AppRuntime.log.add("AI", "CONNECTION_TEST success=${result.isSuccess}")
        }
    }

    private fun render() {
        val snapshot = settings.snapshot()
        rendering = true
        binding.aiSwitch.isChecked = snapshot.enabled
        rendering = false
        binding.keyStatusText.setText(
            if (snapshot.hasApiKey) R.string.ai_key_configured else R.string.ai_key_not_configured,
        )
        binding.thresholdSeek.progress = snapshot.longMessageThreshold
        binding.thresholdValue.text =
            getString(R.string.ai_threshold_value, snapshot.longMessageThreshold)
    }

    private fun toast(resource: Int) {
        Toast.makeText(this, resource, Toast.LENGTH_LONG).show()
    }
}
