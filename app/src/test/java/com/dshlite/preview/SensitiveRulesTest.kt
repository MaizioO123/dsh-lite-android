package com.dshlite.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveRulesTest {
    @Test
    fun blocksProtectedSystemPackages() {
        assertTrue(SensitiveRules.isBlockedPackage("com.android.settings"))
        assertTrue(SensitiveRules.isBlockedPackage("com.android.permissioncontroller"))
        assertTrue(SensitiveRules.isBlockedPackage("com.google.android.permissioncontroller"))
        assertTrue(SensitiveRules.isBlockedPackage("com.android.packageinstaller"))
        assertTrue(SensitiveRules.isBlockedPackage("com.android.systemui"))
    }

    @Test
    fun blocksPackageSubPackages() {
        assertTrue(SensitiveRules.isBlockedPackage("com.android.settings.intelligence"))
        assertTrue(SensitiveRules.isBlockedPackage("com.android.settings.foo.bar"))
    }

    @Test
    fun blocksBankingAndPaymentPackages() {
        assertTrue(SensitiveRules.isBlockedPackage("com.eg.android.AlipayGphone"))
        assertTrue(SensitiveRules.isBlockedPackage("com.icbc"))
        assertTrue(SensitiveRules.isBlockedPackage("com.icbc.mobile"))
        assertTrue(SensitiveRules.isBlockedPackage("com.google.android.apps.authenticator2"))
    }

    @Test
    fun allowsOrdinaryPackages() {
        assertFalse(SensitiveRules.isBlockedPackage("com.android.chrome"))
        assertFalse(SensitiveRules.isBlockedPackage("com.google.android.apps.nexuslauncher"))
        assertFalse(SensitiveRules.isBlockedPackage("com.android.settingsfoo"))
        assertFalse(SensitiveRules.isBlockedPackage("org.example.chat"))
    }

    @Test
    fun detectsPaymentAndOtpKeywords() {
        assertEquals("确认支付", SensitiveRules.findSensitiveKeyword("请确认支付金额"))
        assertEquals("验证码", SensitiveRules.findSensitiveKeyword("您的验证码是 123456"))
        assertEquals("转账", SensitiveRules.findSensitiveKeyword("向张三转账"))
        assertEquals("银行卡", SensitiveRules.findSensitiveKeyword("绑定银行卡"))
        assertEquals("支付", SensitiveRules.findSensitiveKeyword("扫码支付"))
    }

    @Test
    fun ignoresOrdinaryText() {
        assertNull(SensitiveRules.findSensitiveKeyword("普通聊天内容 hello"))
        assertNull(SensitiveRules.findSensitiveKeyword(""))
    }
}
