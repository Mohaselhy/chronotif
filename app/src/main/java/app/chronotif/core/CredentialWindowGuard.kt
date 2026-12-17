// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.core

/** Local window-state metadata only; no credential contents, input or window tree. */
internal class CredentialWindowGuard {
    var active = false
        private set

    fun observe(packageName: String, className: String, locked: Boolean): Boolean {
        val before = active
        if (!locked) reset()
        else if (packageName == "com.android.systemui") {
            val name = className.substringAfterLast('.').lowercase(java.util.Locale.ROOT)
            // AOSP and Samsung keyguard credential surfaces; generic SystemUI
            // windows and the keyguard host alone are not proof of a return.
            if (name in credentialClasses) active = true
            else if (name in lockReturnClasses) active = false
        }
        return before != active
    }

    fun reset() { active = false }

    private companion object {
        val credentialClasses = setOf(
            "keyguardpinview", "keyguardsecpinview",
            "keyguardpasswordview", "keyguardsecpasswordview",
            "keyguardpatternview", "keyguardsecpatternview",
            "keyguardsimpinview", "keyguardsimpukview",
            "keyguardsecsimpinview", "keyguardsecsimpukview",
            "keyguardbouncer", "keyguardbouncerview",
            "keyguardsecuritycontainer", "keyguardsecsecuritycontainer",
            "keyguardsecurityviewflipper", "primarybouncer"
        )
        val lockReturnClasses = setOf("keyguardstatusview", "keyguardclockswitch")
    }
}
