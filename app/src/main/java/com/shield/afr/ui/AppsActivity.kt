package com.shield.afr.ui

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.shield.afr.R
import com.shield.afr.ShieldAfrApp
import com.shield.afr.data.AppCatalog
import com.shield.afr.data.AppRule
import com.shield.afr.data.InstalledAppInfo
import com.shield.afr.data.LocaleHelper
import com.shield.afr.data.LogStore
import com.shield.afr.data.PrefsStore
import com.shield.afr.service.AfrService

class AppsActivity : AppCompatActivity() {

    private lateinit var txtSummary: TextView
    private lateinit var btnAddApp: Button
    private lateinit var btnModeToggle: Button
    private lateinit var headerSimple: View
    private lateinit var headerExpert: View
    private lateinit var rvApps: RecyclerView
    private lateinit var txtEmpty: TextView
    private lateinit var adapter: AppsAdapter
    private var rules: MutableList<AppRule> = mutableListOf()
    private var expertMode = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_apps)

        val btnBack = findViewById<Button>(R.id.btnBack)
        txtSummary = findViewById(R.id.txtAppsSummary)
        btnAddApp = findViewById(R.id.btnAddApp)
        btnModeToggle = findViewById(R.id.btnAppsModeToggle)
        headerSimple = findViewById(R.id.headerSimple)
        headerExpert = findViewById(R.id.headerExpert)
        rvApps = findViewById(R.id.rvApps)
        txtEmpty = findViewById(R.id.txtAppsEmpty)

        expertMode = ShieldAfrApp.instance.prefs.expertMode

        btnBack.setOnClickListener { finish() }
        btnAddApp.setOnClickListener { showAddAppDialog() }
        btnModeToggle.setOnClickListener {
            expertMode = !expertMode
            ShieldAfrApp.instance.prefs.expertMode = expertMode
            applyModeUi()
            AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
        }

        rules = loadInstalledRules().toMutableList()
        adapter = AppsAdapter(rules, expertMode) { updated ->
            ShieldAfrApp.instance.prefs.upsertRule(updated)
            val idx = rules.indexOfFirst { it.packageName == updated.packageName }
            if (idx >= 0) {
                rules[idx] = updated
            }
            updateSummary()
            AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
        }

        rvApps.layoutManager = LinearLayoutManager(this)
        rvApps.adapter = adapter
        applyModeUi()
        updateEmptyState()
        updateSummary()
    }

    private fun applyModeUi() {
        headerSimple.visibility = if (expertMode) View.GONE else View.VISIBLE
        headerExpert.visibility = if (expertMode) View.VISIBLE else View.GONE
        btnModeToggle.setText(if (expertMode) R.string.btn_simple_mode else R.string.btn_expert_mode)
        adapter.setExpertMode(expertMode)
        updateSummary()
    }

    private fun updateEmptyState() {
        val empty = rules.isEmpty()
        rvApps.visibility = if (empty) View.GONE else View.VISIBLE
        txtEmpty.visibility = if (empty) View.VISIBLE else View.GONE
    }

    private fun updateSummary() {
        val activeCount = rules.count { it.enabled }
        val disabledCount = rules.size - activeCount
        txtSummary.text = if (expertMode) {
            getString(R.string.apps_summary_expert_fmt, activeCount, disabledCount)
        } else {
            getString(R.string.apps_summary_simple_fmt, activeCount)
        }
    }

    private fun queryInstalledApps(): Map<String, InstalledAppInfo> {
        val pm = packageManager
        val result = linkedMapOf<String, InstalledAppInfo>()

        fun collectFromIntent(category: String) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(category)
            val resolved = pm.queryIntentActivities(intent, 0)
            for (info in resolved) {
                val pkg = info.activityInfo.packageName
                if (result.containsKey(pkg)) continue
                val appInfo = info.activityInfo.applicationInfo
                val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val isUpdatedSystem = (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                val label = info.loadLabel(pm).toString().ifBlank { pkg }
                result[pkg] = InstalledAppInfo(pkg, label, isSystem, isUpdatedSystem)
            }
        }

        collectFromIntent(Intent.CATEGORY_LEANBACK_LAUNCHER)
        collectFromIntent(Intent.CATEGORY_LAUNCHER)

        // Also check preconfigured + saved rule packages directly via <queries>
        val knownPkgs = (ShieldAfrApp.instance.prefs.getRules().map { it.packageName } +
            PrefsStore.defaultRules().map { it.packageName }).toSet()
        for (pkg in knownPkgs) {
            if (result.containsKey(pkg)) continue
            try {
                val ai = pm.getApplicationInfo(pkg, 0)
                val label = pm.getApplicationLabel(ai).toString().ifBlank { pkg }
                val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val isUpdatedSystem = (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                result[pkg] = InstalledAppInfo(pkg, label, isSystem, isUpdatedSystem)
            } catch (_: PackageManager.NameNotFoundException) {
                // Not installed — kept in presets for future installation
            }
        }
        return result
    }

    private fun loadInstalledRules(): List<AppRule> {
        val installedPkgs = queryInstalledApps().keys
        val saved = ShieldAfrApp.instance.prefs.getRules()
        return AppCatalog.filterInstalledRules(
            savedRules = saved,
            defaultPresets = PrefsStore.defaultRules(),
            installedPackages = installedPkgs
        )
    }

    private fun showAddAppDialog() {
        val installed = queryInstalledApps().values.toList()
        val existingPkgs = rules.map { it.packageName }.toSet()
        val addable = AppCatalog.filterAddableApps(
            candidates = installed,
            existingRulePackages = existingPkgs,
            selfPackage = packageName
        )

        if (addable.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle(R.string.add_app_title)
                .setMessage(R.string.add_app_empty)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }

        val badgeText = getString(R.string.add_app_native_afr_badge)
        val warnColor = ContextCompat.getColor(this, R.color.status_warn)
        val mutedColor = ContextCompat.getColor(this, R.color.text_muted)

        val labels = addable.map { app ->
            val sb = SpannableStringBuilder(app.label)
            if (AppCatalog.hasLikelyNativeAfr(app.packageName, app.label)) {
                val start = sb.length
                sb.append("  ·  ").append(badgeText)
                sb.setSpan(ForegroundColorSpan(warnColor), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else {
                val start = sb.length
                sb.append("\n").append(app.packageName)
                sb.setSpan(ForegroundColorSpan(mutedColor), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            sb as CharSequence
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle(R.string.add_app_title)
            .setItems(labels) { _, which ->
                val chosen = addable[which]
                if (AppCatalog.hasLikelyNativeAfr(chosen.packageName, chosen.label)) {
                    confirmAddNativeAfrApp(chosen)
                } else {
                    addAppRule(chosen, enabled = true)
                }
            }
            .setNegativeButton(R.string.add_app_cancel, null)
            .show()
            .also { dialog ->
                dialog.window?.decorView?.setBackgroundColor(Color.parseColor("#1C1B19"))
            }
    }

    private fun confirmAddNativeAfrApp(app: InstalledAppInfo) {
        AlertDialog.Builder(this)
            .setTitle(R.string.add_app_native_afr_confirm_title)
            .setMessage(getString(R.string.add_app_native_afr_confirm_msg, app.label))
            .setPositiveButton(R.string.add_app_confirm_add_off) { _, _ ->
                addAppRule(app, enabled = false)
            }
            .setNeutralButton(R.string.add_app_confirm_add_on) { _, _ ->
                addAppRule(app, enabled = true)
            }
            .setNegativeButton(R.string.add_app_cancel, null)
            .show()
            .also { dialog ->
                dialog.window?.decorView?.setBackgroundColor(Color.parseColor("#1C1B19"))
            }
    }

    private fun addAppRule(app: InstalledAppInfo, enabled: Boolean) {
        val preset = PrefsStore.defaultRules().firstOrNull { it.packageName == app.packageName }
        val newRule = preset?.copy(displayName = app.label, enabled = enabled)
            ?: AppRule(packageName = app.packageName, displayName = app.label, enabled = enabled)
        ShieldAfrApp.instance.prefs.upsertRule(newRule)
        LogStore.info("App añadida: ${newRule.displayName} (${newRule.packageName}, enabled=${newRule.enabled})")

        rules.clear()
        rules.addAll(loadInstalledRules())
        adapter.notifyDataSetChanged()
        updateEmptyState()
        updateSummary()
        AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
        Toast.makeText(this, getString(R.string.add_app_added_fmt, newRule.displayName), Toast.LENGTH_SHORT).show()
    }
}
