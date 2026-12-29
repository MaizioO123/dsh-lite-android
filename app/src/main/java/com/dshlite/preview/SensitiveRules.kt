package com.dshlite.preview

/** Pure rules for sensitive app / payment / OTP screening. */
object SensitiveRules {
    private val BLOCKED_PACKAGES = setOf(
        "com.android.settings",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.systemui",
        "com.eg.android.AlipayGphone",
        "com.unionpay",
        "com.icbc",
        "com.chinamworld.main",
        "com.chinamworld.bocmbci",
        "com.android.bankabc",
        "com.cmbchina.ccd.pluto.cmbActivity",
        "com.bankcomm.Bankcomm",
        "com.yitong.mbank.psbc",
        "com.ecitic.bank.mobile",
        "com.cgbchina.xpt",
        "com.spdbccc.app",
        "com.google.android.apps.authenticator2",
    )

    private val KEYWORDS = listOf(
        "支付密码", "收付款", "确认支付", "付款", "转账", "银行卡", "验证码", "输入密码",
        "支付", "钱包", "提现", "免密支付", "自动扣款",
    )

    fun isBlockedPackage(pkg: String): Boolean =
        BLOCKED_PACKAGES.any { pkg == it || pkg.startsWith("$it.") }

    fun findSensitiveKeyword(text: String): String? =
        KEYWORDS.firstOrNull { text.contains(it) }
}
