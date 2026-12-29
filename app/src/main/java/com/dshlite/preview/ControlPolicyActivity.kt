package com.dshlite.preview

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

/**
 * Phone-control policy editor: extra allow/block lists and per-category
 * confirmation toggles. Built-in sensitive apps remain unconditionally blocked.
 */
@SuppressLint("SetTextI18n")
class ControlPolicyActivity : Activity() {
    private var darkTheme = false
    private lateinit var allowlistModeButton: Button
    private lateinit var allowContainer: LinearLayout
    private lateinit var blockContainer: LinearLayout
    private lateinit var summaryText: TextView
    private val confirmBoxes = LinkedHashMap<ControlPolicy.Category, CheckBox>()

    private val bg get() = if (darkTheme) Color.parseColor("#111318") else Color.WHITE
    private val fg get() = if (darkTheme) Color.parseColor("#E6E8EC") else Color.BLACK
    private val sub get() = if (darkTheme) Color.parseColor("#A0A8B5") else Color.parseColor("#444444")

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        darkTheme = StartupTheme.isDark(this)
        setTheme(if (darkTheme) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(bg))
        window.statusBarColor = bg
        window.navigationBarColor = bg
        var flags = window.decorView.systemUiVisibility
        flags = if (darkTheme) {
            flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        } else {
            flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        window.decorView.systemUiVisibility = flags
        buildUi()
        refreshPolicy()
    }

    private fun buildUi() {
        val root = ScrollView(this).apply { setBackgroundColor(bg) }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(32))
            setBackgroundColor(bg)
        }
        root.addView(column)
        setContentView(root)

        column.addView(TextView(this).apply {
            text = "手机操控策略"
            textSize = 24f
            setTextColor(fg)
        })
        column.addView(note(
            "内置敏感应用（系统设置、权限/安装器、支付/银行/验证器等）始终禁止，无法通过白名单放行。\n" +
                "这里可以添加额外的禁止或允许应用，并调整哪些动作需要逐次确认。\n\n" +
                "默认四类动作全部需要每次弹窗确认；即使关闭某类的确认，总开关、频率限制、敏感界面、禁止应用和审计日志仍然生效。",
        ))

        column.addView(heading("应用清单"))
        allowlistModeButton = Button(this).apply {
            textSize = 13f
            isAllCaps = false
            gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            setOnClickListener { toggleAllowlistMode() }
        }
        column.addView(allowlistModeButton, matchWrap(top = 6))
        column.addView(note("开启“仅允许清单内应用”后，不在允许清单里的应用都会被拦截；请先把需要操控的应用加入允许清单。"))

        column.addView(subheading("允许的应用（仅允许清单模式生效）"))
        allowContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(allowContainer, matchWrap(top = 4))
        column.addView(Button(this).apply {
            text = "添加允许应用"
            setOnClickListener { showAppPicker(true) }
        }, matchWrap(top = 6))

        column.addView(subheading("额外禁止的应用"))
        blockContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(blockContainer, matchWrap(top = 4))
        column.addView(Button(this).apply {
            text = "添加禁止应用"
            setOnClickListener { showAppPicker(false) }
        }, matchWrap(top = 6))
        column.addView(note("内置敏感应用始终禁止；把它们加入允许清单也不会放行。"))

        column.addView(heading("确认策略"))
        summaryText = TextView(this).apply {
            textSize = 13f
            setTextColor(sub)
            setLineSpacing(0f, 1.25f)
            setPadding(0, dp(4), 0, dp(6))
        }
        column.addView(summaryText)
        for (category in ControlPolicy.Category.entries) {
            val box = CheckBox(this).apply {
                text = "${category.label}：每次执行前弹窗确认"
                textSize = 13f
                setTextColor(fg)
                setOnCheckedChangeListener { _, checked ->
                    if (checked != ControlPolicy.requiresConfirmation(this@ControlPolicyActivity, toolFor(category))) {
                        ControlPolicy.setRequiresConfirmation(this@ControlPolicyActivity, category, checked)
                        refreshSummary()
                    }
                }
            }
            confirmBoxes[category] = box
            column.addView(box, matchWrap(top = 4))
        }
        column.addView(Button(this).apply {
            text = "恢复默认确认策略（四类全部需要确认）"
            setOnClickListener {
                for (category in ControlPolicy.Category.entries) {
                    ControlPolicy.setRequiresConfirmation(this@ControlPolicyActivity, category, true)
                }
                refreshPolicy()
                Toast.makeText(this@ControlPolicyActivity, "已恢复默认确认策略", Toast.LENGTH_SHORT).show()
            }
        }, matchWrap(top = 8))

        column.addView(Button(this).apply {
            text = "返回"
            setOnClickListener { finish() }
        }, matchWrap(top = 16))
    }

    private fun matchWrap(top: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(top) }

    private fun note(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(sub)
        setLineSpacing(0f, 1.25f)
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun heading(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 18f
        setTextColor(fg)
        setPadding(0, dp(24), 0, 0)
    }

    private fun subheading(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(fg)
        setPadding(0, dp(14), 0, 0)
    }

    private fun toolFor(category: ControlPolicy.Category): String = when (category) {
        ControlPolicy.Category.SCREENSHOT -> "screen_shot"
        ControlPolicy.Category.TOUCH -> "tap"
        ControlPolicy.Category.INPUT -> "input_text"
        ControlPolicy.Category.NAVIGATION -> "press_key"
    }

    private fun refreshSummary() {
        summaryText.text = "当前：" + ControlPolicy.confirmationSummary(this)
    }

    private fun refreshPolicy() {
        allowlistModeButton.text = "仅允许清单内应用：" +
            if (ControlPolicy.allowlistMode(this)) "已开启（点击关闭）" else "已关闭（点击开启）"
        for ((category, box) in confirmBoxes) {
            val required = ControlPolicy.requiresConfirmation(this, toolFor(category))
            if (box.isChecked != required) box.isChecked = required
        }
        fillList(allowContainer, ControlPolicy.allowedPackages(this), "允许") { pkg ->
            ControlPolicy.setAllowedPackages(this, ControlPolicy.allowedPackages(this) - pkg)
        }
        fillList(blockContainer, ControlPolicy.blockedPackages(this), "禁止") { pkg ->
            ControlPolicy.setBlockedPackages(this, ControlPolicy.blockedPackages(this) - pkg)
        }
        refreshSummary()
    }

    private fun fillList(container: LinearLayout, packages: Set<String>, label: String, onRemove: (String) -> Unit) {
        container.removeAllViews()
        if (packages.isEmpty()) {
            container.addView(TextView(this).apply {
                text = "（空）"
                textSize = 12f
                setTextColor(sub)
                setPadding(dp(4), dp(4), dp(4), dp(4))
            })
            return
        }
        val pm = packageManager
        for (pkg in packages.sorted()) {
            val appLabel = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
            container.addView(Button(this).apply {
                text = "$appLabel ($pkg) — 点击移除"
                textSize = 12f
                isAllCaps = false
                gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                setOnClickListener {
                    AlertDialog.Builder(this@ControlPolicyActivity)
                        .setTitle("从${label}清单移除")
                        .setMessage("$appLabel\n$pkg")
                        .setPositiveButton("移除") { _, _ ->
                            onRemove(pkg)
                            refreshPolicy()
                        }
                        .setNegativeButton("取消", null)
                        .show()
                }
            }, matchWrap(top = 4))
        }
    }

    private fun toggleAllowlistMode() {
        val newValue = !ControlPolicy.allowlistMode(this)
        if (!newValue) {
            ControlPolicy.setAllowlistMode(this, false)
            refreshPolicy()
            return
        }
        val count = ControlPolicy.allowedPackages(this).size
        AlertDialog.Builder(this)
            .setTitle("开启仅允许清单模式")
            .setMessage("开启后，不在允许清单内的应用都会被拦截。\n\n当前允许清单：$count 个应用。\n内置敏感应用始终禁止。")
            .setPositiveButton("开启") { _, _ ->
                ControlPolicy.setAllowlistMode(this, true)
                refreshPolicy()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showAppPicker(forAllowlist: Boolean) {
        val existing = if (forAllowlist) ControlPolicy.allowedPackages(this) else ControlPolicy.blockedPackages(this)
        val pm = packageManager
        val apps = ArrayList<Pair<String, String>>()
        for (ai in pm.getInstalledApplications(0)) {
            if (ai.packageName == packageName || ai.packageName in existing) continue
            if (forAllowlist && SensitiveRules.isBlockedPackage(ai.packageName)) continue
            val label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(ai.packageName)
            apps.add(label to ai.packageName)
        }
        apps.sortWith(compareBy({ it.first.lowercase(Locale.ROOT) }, { it.second }))
        if (apps.isEmpty()) {
            Toast.makeText(this, "没有可添加的应用", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = apps.map { "${it.first} (${it.second})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(if (forAllowlist) "选择要允许的应用" else "选择要额外禁止的应用")
            .setItems(labels) { _, which ->
                val pkg = apps[which].second
                if (forAllowlist) {
                    ControlPolicy.setAllowedPackages(this, ControlPolicy.allowedPackages(this) + pkg)
                    ControlPolicy.setBlockedPackages(this, ControlPolicy.blockedPackages(this) - pkg)
                } else {
                    ControlPolicy.setBlockedPackages(this, ControlPolicy.blockedPackages(this) + pkg)
                    ControlPolicy.setAllowedPackages(this, ControlPolicy.allowedPackages(this) - pkg)
                }
                refreshPolicy()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
