package com.notinomi.audioroutetest

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.notinomi.audioroutetest.databinding.ActivityAppSelectionBinding
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppSelectionActivity : AppCompatActivity() {
    private data class AppEntry(val packageName: String, val label: String)
    private data class RowHolder(
        val icon: ImageView,
        val label: TextView,
        val checkBox: CheckBox,
    )

    private lateinit var binding: ActivityAppSelectionBinding
    private lateinit var preferences: NotificationPreferences
    private val selected = mutableSetOf<String>()
    private val iconCache = mutableMapOf<String, Drawable>()
    private var allApps: List<AppEntry> = emptyList()
    private var visibleApps: List<AppEntry> = emptyList()
    private val adapter = object : BaseAdapter() {
        override fun getCount(): Int = visibleApps.size
        override fun getItem(position: Int): AppEntry = visibleApps[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row: LinearLayout
            val holder: RowHolder
            if (convertView == null) {
                row = LinearLayout(this@AppSelectionActivity).apply {
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(dp(8), dp(8), dp(4), dp(8))
                    minimumHeight = dp(60)
                }
                val icon = ImageView(this@AppSelectionActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
                }
                val label = TextView(this@AppSelectionActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { marginStart = dp(12) }
                    setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                    textSize = 15f
                    setTypeface(typeface, Typeface.BOLD)
                }
                val checkBox = CheckBox(this@AppSelectionActivity)
                row.addView(icon)
                row.addView(label)
                row.addView(checkBox)
                holder = RowHolder(icon, label, checkBox)
                row.tag = holder
            } else {
                row = convertView as LinearLayout
                holder = row.tag as RowHolder
            }
            val app = getItem(position)
            holder.label.text = app.label
            holder.checkBox.setOnCheckedChangeListener(null)
            holder.checkBox.isChecked = app.packageName in selected
            holder.checkBox.setOnCheckedChangeListener { _, checked ->
                setSelected(app.packageName, checked)
            }
            holder.icon.setImageDrawable(
                iconCache.getOrPut(app.packageName) {
                    runCatching { packageManager.getApplicationIcon(app.packageName) }
                        .getOrDefault(applicationInfo.loadIcon(packageManager))
                },
            )
            row.setOnClickListener {
                setSelected(app.packageName, app.packageName !in selected)
                notifyDataSetChanged()
            }
            return row
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityAppSelectionBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySafeDrawingInsets()
        preferences = NotificationPreferences(applicationContext)
        selected += preferences.snapshot().allowedPackages
        binding.appList.adapter = adapter
        binding.backButton.setOnClickListener { finish() }
        binding.selectAllButton.setOnClickListener {
            selected += visibleApps.map { it.packageName }
            adapter.notifyDataSetChanged()
            renderCount()
        }
        binding.clearButton.setOnClickListener {
            selected.clear()
            adapter.notifyDataSetChanged()
            renderCount()
        }
        binding.saveButton.setOnClickListener {
            preferences.setAllowedPackages(selected)
            if (selected.isEmpty() && preferences.snapshot().enabled) {
                preferences.setEnabled(false)
                AnnouncementForegroundService.stop(this)
            }
            AppRuntime.log.add("UI", "ALLOWED_APPS_CHANGED count=${selected.size}")
            finish()
        }
        binding.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) =
                Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filter(s?.toString().orEmpty())
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })
        loadApps()
        renderCount()
    }

    private fun loadApps() {
        binding.loadingProgress.visibility = View.VISIBLE
        lifecycleScope.launch {
            allApps = withContext(Dispatchers.Default) { queryApps() }
            binding.loadingProgress.visibility = View.GONE
            filter(binding.searchInput.text?.toString().orEmpty())
        }
    }

    private fun queryApps(): List<AppEntry> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val results = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }
        val collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE)
        return results.mapNotNull {
            val packageName = it.activityInfo?.packageName ?: return@mapNotNull null
            if (packageName == this.packageName) return@mapNotNull null
            AppEntry(packageName, it.loadLabel(packageManager).toString().ifBlank { "未命名 App" })
        }.distinctBy { it.packageName }.sortedWith(
            compareByDescending<AppEntry> {
                it.packageName == NotificationPreferences.WECHAT_PACKAGE
            }.thenComparator { first, second -> collator.compare(first.label, second.label) },
        )
    }

    private fun filter(query: String) {
        val keyword = query.trim()
        visibleApps = allApps.filter {
            keyword.isBlank() ||
                it.label.contains(keyword, ignoreCase = true) ||
                it.packageName.contains(keyword, ignoreCase = true)
        }
        adapter.notifyDataSetChanged()
        renderCount()
    }

    private fun setSelected(packageName: String, checked: Boolean) {
        if (checked) selected += packageName else selected -= packageName
        renderCount()
    }

    private fun renderCount() {
        binding.selectedCountText.text = getString(R.string.selected_apps_count, selected.size)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
