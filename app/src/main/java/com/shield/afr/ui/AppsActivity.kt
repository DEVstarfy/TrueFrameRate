package com.shield.afr.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.shield.afr.R
import com.shield.afr.ShieldAfrApp
import com.shield.afr.data.AppRule
import com.shield.afr.data.LocaleHelper
import com.shield.afr.service.AfrService

class AppsActivity : AppCompatActivity() {

    private lateinit var txtSummary: TextView
    private lateinit var btnModeToggle: Button
    private lateinit var headerSimple: View
    private lateinit var headerExpert: View
    private lateinit var rvApps: RecyclerView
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
        btnModeToggle = findViewById(R.id.btnAppsModeToggle)
        headerSimple = findViewById(R.id.headerSimple)
        headerExpert = findViewById(R.id.headerExpert)
        rvApps = findViewById(R.id.rvApps)

        expertMode = ShieldAfrApp.instance.prefs.expertMode

        btnBack.setOnClickListener { finish() }
        btnModeToggle.setOnClickListener {
            expertMode = !expertMode
            ShieldAfrApp.instance.prefs.expertMode = expertMode
            applyModeUi()
            AfrService.start(this, AfrService.ACTION_SETTINGS_CHANGED)
        }

        rules = loadMergedRules().toMutableList()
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
        updateSummary()
    }

    private fun applyModeUi() {
        headerSimple.visibility = if (expertMode) View.GONE else View.VISIBLE
        headerExpert.visibility = if (expertMode) View.VISIBLE else View.GONE
        btnModeToggle.setText(if (expertMode) R.string.btn_simple_mode else R.string.btn_expert_mode)
        adapter.setExpertMode(expertMode)
        updateSummary()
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

    private fun loadMergedRules(): List<AppRule> {
        val saved = ShieldAfrApp.instance.prefs.getRules()
        val byPkg = linkedMapOf<String, AppRule>()
        for (rule in saved) {
            byPkg[rule.packageName] = rule
        }

        val pm = packageManager
        val discovered = mutableListOf<AppRule>()
        val tvIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val resolved = pm.queryIntentActivities(tvIntent, 0)
        for (info in resolved) {
            val pkg = info.activityInfo.packageName
            if (pkg == packageName || byPkg.containsKey(pkg)) continue
            val label = info.loadLabel(pm).toString()
            discovered.add(AppRule(packageName = pkg, displayName = label, enabled = false))
        }
        discovered.sortBy { it.displayName.lowercase() }

        val enabledFirst = byPkg.values.sortedWith(
            compareByDescending<AppRule> { it.enabled }.thenBy { it.displayName.lowercase() }
        )
        return enabledFirst + discovered
    }
}
