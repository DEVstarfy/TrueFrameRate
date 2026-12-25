package com.shield.afr.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.shield.afr.R
import com.shield.afr.data.AppRule
import com.shield.afr.data.FpsFamily
import com.shield.afr.data.SwitchMode
import com.shield.afr.data.formatTargetChip

class AppsAdapter(
    private val items: MutableList<AppRule>,
    private var expertMode: Boolean,
    private val onRuleChanged: (AppRule) -> Unit
) : RecyclerView.Adapter<AppsAdapter.Holder>() {

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val name: TextView = view.findViewById(R.id.txtItemName)
        val pkg: TextView = view.findViewById(R.id.txtItemPkg)
        val toggle: Button = view.findViewById(R.id.btnToggleEnabled)
        val groupSimple: View = view.findViewById(R.id.groupSimpleChips)
        val simpleStrategy: Button = view.findViewById(R.id.btnSimpleStrategy)
        val simpleFixedHz: Button = view.findViewById(R.id.btnSimpleFixedHz)
        val groupExpert: View = view.findViewById(R.id.groupExpertChips)
        val p24: Button = view.findViewById(R.id.btnPref24)
        val p25: Button = view.findViewById(R.id.btnPref25)
        val p30: Button = view.findViewById(R.id.btnPref30)
        val p60: Button = view.findViewById(R.id.btnPref60)
        val fixed: Button = view.findViewById(R.id.btnFixedOpen)
        val switchMode: Button = view.findViewById(R.id.btnSwitchMode)
    }

    fun setExpertMode(expert: Boolean) {
        if (expertMode == expert) return
        expertMode = expert
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_app_rule, parent, false)
        return Holder(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val rule = items[position]
        val ctx = holder.itemView.context

        holder.name.text = rule.displayName
        holder.pkg.text = rule.packageName
        holder.pkg.visibility = if (expertMode) View.VISIBLE else View.GONE
        holder.name.setTextColor(
            ContextCompat.getColor(ctx, if (rule.enabled) R.color.text_primary else R.color.text_secondary)
        )

        if (rule.enabled) {
            holder.toggle.text = "ON"
            holder.toggle.setBackgroundResource(R.drawable.bg_chip_ok)
            holder.toggle.setTextColor(ContextCompat.getColor(ctx, R.color.status_ok))
        } else {
            holder.toggle.text = "OFF"
            holder.toggle.setBackgroundResource(R.drawable.bg_chip_tv)
            holder.toggle.setTextColor(ContextCompat.getColor(ctx, R.color.text_muted))
        }

        holder.groupSimple.visibility = if (expertMode) View.GONE else View.VISIBLE
        holder.groupExpert.visibility = if (expertMode) View.VISIBLE else View.GONE

        // Simple mode: single friendly preset label + Hz picker when fixed mode is active
        holder.simpleStrategy.text = simpleStrategyLabel(ctx, rule)
        val isCombinedOrSpecial = rule.fixedModeFps != null || rule.switchMode != SwitchMode.DIRECT
        if (rule.enabled && isCombinedOrSpecial) {
            holder.simpleStrategy.setBackgroundResource(R.drawable.bg_chip_active)
            holder.simpleStrategy.setTextColor(ContextCompat.getColor(ctx, R.color.accent_terracotta))
        } else {
            holder.simpleStrategy.setBackgroundResource(R.drawable.bg_chip_tv)
            holder.simpleStrategy.setTextColor(
                ContextCompat.getColor(ctx, if (rule.enabled) R.color.text_primary else R.color.text_muted)
            )
        }

        if (rule.fixedModeFps != null) {
            holder.simpleFixedHz.visibility = View.VISIBLE
            holder.simpleFixedHz.text = "${formatTargetChip(rule.fixedModeFps)} Hz"
            if (rule.enabled) {
                holder.simpleFixedHz.setBackgroundResource(R.drawable.bg_chip_active)
                holder.simpleFixedHz.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            } else {
                holder.simpleFixedHz.setBackgroundResource(R.drawable.bg_chip_tv)
                holder.simpleFixedHz.setTextColor(ContextCompat.getColor(ctx, R.color.text_muted))
            }
        } else {
            holder.simpleFixedHz.visibility = View.GONE
        }

        // Expert chips
        bindFamilyChip(ctx, holder.p24, rule.pref24, rule.enabled)
        bindFamilyChip(ctx, holder.p25, rule.pref25, rule.enabled)
        bindFamilyChip(ctx, holder.p30, rule.pref30, rule.enabled)
        bindFamilyChip(ctx, holder.p60, rule.pref60, rule.enabled)

        holder.fixed.text = if (rule.fixedModeFps != null) {
            formatTargetChip(rule.fixedModeFps)
        } else {
            ctx.getString(R.string.chip_auto)
        }
        if (rule.fixedModeFps != null && rule.enabled) {
            holder.fixed.setBackgroundResource(R.drawable.bg_chip_active)
            holder.fixed.setTextColor(ContextCompat.getColor(ctx, R.color.accent_terracotta))
        } else {
            holder.fixed.setBackgroundResource(R.drawable.bg_chip_tv)
            holder.fixed.setTextColor(ContextCompat.getColor(ctx, R.color.text_muted))
        }

        holder.switchMode.text = switchModeLabel(ctx, rule.switchMode)
        if (rule.switchMode != SwitchMode.DIRECT && rule.enabled) {
            holder.switchMode.setBackgroundResource(R.drawable.bg_chip_active)
            holder.switchMode.setTextColor(ContextCompat.getColor(ctx, R.color.accent_terracotta))
        } else {
            holder.switchMode.setBackgroundResource(R.drawable.bg_chip_tv)
            holder.switchMode.setTextColor(
                ContextCompat.getColor(ctx, if (rule.enabled) R.color.text_primary else R.color.text_muted)
            )
        }

        holder.toggle.setOnClickListener {
            updateItem(holder.bindingAdapterPosition) { it.copy(enabled = !it.enabled) }
        }
        holder.simpleStrategy.setOnClickListener {
            updateItem(holder.bindingAdapterPosition) { cycleSimplePreset(it) }
        }
        holder.simpleFixedHz.setOnClickListener {
            updateItem(holder.bindingAdapterPosition) { cycleFixedHzOnly(it) }
        }
        holder.p24.setOnClickListener {
            updateItem(holder.bindingAdapterPosition) { cycleFamily(it, FpsFamily.F24) }
        }
        holder.p25.setOnClickListener {
            updateItem(holder.bindingAdapterPosition) { cycleFamily(it, FpsFamily.F25) }
        }
        holder.p30.setOnClickListener {
            updateItem(holder.bindingAdapterPosition) { cycleFamily(it, FpsFamily.F30) }
        }
        holder.p60.setOnClickListener {
            updateItem(holder.bindingAdapterPosition) { cycleFamily(it, FpsFamily.F60) }
        }
        holder.fixed.setOnClickListener {
            updateItem(holder.bindingAdapterPosition) { cycleFixedMode(it) }
        }
        holder.switchMode.setOnClickListener {
            updateItem(holder.bindingAdapterPosition) { cycleSwitchMode(it) }
        }
    }

    private fun simpleStrategyLabel(ctx: Context, rule: AppRule): String = when {
        rule.fixedModeFps != null && rule.switchMode == SwitchMode.REOPEN ->
            ctx.getString(R.string.strategy_fixed_reopen)
        rule.fixedModeFps != null -> ctx.getString(R.string.strategy_fixed)
        rule.switchMode == SwitchMode.REOPEN -> ctx.getString(R.string.strategy_reopen)
        rule.switchMode == SwitchMode.PAUSE -> ctx.getString(R.string.strategy_pause)
        else -> ctx.getString(R.string.strategy_direct)
    }

    private fun switchModeLabel(ctx: Context, mode: SwitchMode): String = when (mode) {
        SwitchMode.DIRECT -> ctx.getString(R.string.switch_mode_direct)
        SwitchMode.PAUSE -> ctx.getString(R.string.switch_mode_pause)
        SwitchMode.REOPEN -> ctx.getString(R.string.switch_mode_reopen)
    }

    private fun cycleSimplePreset(rule: AppRule): AppRule {
        val currentIdx = when {
            rule.fixedModeFps != null && rule.switchMode == SwitchMode.REOPEN -> 4
            rule.fixedModeFps != null -> 3
            rule.switchMode == SwitchMode.REOPEN -> 2
            rule.switchMode == SwitchMode.PAUSE -> 1
            else -> 0
        }
        val keepHz = rule.fixedModeFps ?: 23.976
        return when ((currentIdx + 1) % 5) {
            0 -> rule.copy(fixedModeFps = null, switchMode = SwitchMode.DIRECT)
            1 -> rule.copy(fixedModeFps = null, switchMode = SwitchMode.PAUSE)
            2 -> rule.copy(fixedModeFps = null, switchMode = SwitchMode.REOPEN)
            3 -> rule.copy(fixedModeFps = keepHz, switchMode = SwitchMode.DIRECT)
            else -> rule.copy(fixedModeFps = keepHz, switchMode = SwitchMode.REOPEN)
        }
    }

    private fun cycleFixedHzOnly(rule: AppRule): AppRule {
        val idx = FIXED_HZ_CHOICES.indexOfFirst { sameOpt(it, rule.fixedModeFps) }
        val next = FIXED_HZ_CHOICES[(idx + 1) % FIXED_HZ_CHOICES.size]
        return rule.copy(fixedModeFps = next)
    }

    private fun bindFamilyChip(ctx: Context, button: Button, target: Double?, appEnabled: Boolean) {
        button.text = target?.let { formatTargetChip(it) } ?: ctx.getString(R.string.chip_no)
        val colorRes = if (!appEnabled || target == null) R.color.text_muted else R.color.text_primary
        button.setTextColor(ContextCompat.getColor(ctx, colorRes))
        button.setBackgroundResource(R.drawable.bg_chip_tv)
    }

    private fun updateItem(pos: Int, transform: (AppRule) -> AppRule) {
        if (pos == RecyclerView.NO_POSITION || pos !in items.indices) return
        val updated = transform(items[pos])
        items[pos] = updated
        notifyItemChanged(pos)
        onRuleChanged(updated)
    }

    private fun cycleFamily(rule: AppRule, family: FpsFamily): AppRule {
        val opts = family.options()
        val cur = rule.targetForFamily(family)
        val idx = opts.indexOfFirst { sameOpt(it, cur) }
        val next = opts[(idx + 1) % opts.size]
        return rule.withFamilyTarget(family, next)
    }

    private fun cycleFixedMode(rule: AppRule): AppRule {
        val idx = FIXED_OPTIONS.indexOfFirst { sameOpt(it, rule.fixedModeFps) }
        val next = FIXED_OPTIONS[(idx + 1) % FIXED_OPTIONS.size]
        return rule.copy(fixedModeFps = next)
    }

    private fun cycleSwitchMode(rule: AppRule): AppRule {
        val modes = SwitchMode.entries
        val idx = modes.indexOf(rule.switchMode)
        val next = modes[(idx + 1) % modes.size]
        return rule.copy(switchMode = next)
    }

    private fun sameOpt(a: Double?, b: Double?): Boolean {
        if (a == null && b == null) return true
        if (a == null || b == null) return false
        return kotlin.math.abs(a - b) < 0.01
    }

    companion object {
        private val FIXED_HZ_CHOICES = listOf(23.976, 24.0, 25.0, 29.97, 30.0, 50.0, 59.94, 60.0)
        private val FIXED_OPTIONS = listOf(null) + FIXED_HZ_CHOICES
    }
}
