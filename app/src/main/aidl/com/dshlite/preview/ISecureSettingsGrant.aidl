package com.dshlite.preview;

/**
 * Shizuku UserService (runs with shell/root UID) entry used only to grant
 * WRITE_SECURE_SETTINGS to this app so AccessibilityKeeper can restore the
 * accessibility service after the system removes it.
 */
interface ISecureSettingsGrant {
    void grantWriteSecureSettings(int userId, String packageName);
}
