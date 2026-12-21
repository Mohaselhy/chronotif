// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.core

/** Local window-state metadata only; no credential contents, input or window tree. */
internal class CredentialWindowGuard {
    enum class Mode { NORMAL, PIN, PROTECTED }
    var mode = Mode.NORMAL
        private set
    val active: Boolean get() = mode != Mode.NORMAL
    val confirmedPin: Boolean get() = mode == Mode.PIN

    fun observe(packageName: String, className: String, locked: Boolean,
        disappeared: Boolean = false, passwordWindow: Boolean = false,
        uncertainPane: Boolean = false): Boolean {
        val before = mode
        if (!locked) reset()
        else if (packageName == "com.android.systemui") {
            val name = className.substringAfterLast('.').lowercase(java.util.Locale.ROOT)
            when {
                name in lockReturnClasses && !disappeared -> reset()
                name in pinClasses -> mode = if (disappeared) Mode.PROTECTED else Mode.PIN
                name in credentialClasses -> mode = Mode.PROTECTED
                passwordWindow || uncertainPane -> mode = Mode.PROTECTED
            }
        }
        return before != mode
    }

    fun reset() { mode = Mode.NORMAL }

    private companion object {
        val pinClasses = setOf("keyguardpinview", "keyguardsecpinview",
            "keyguardpinviewcontroller", "keyguardsecpinviewcontroller")
        val credentialClasses = setOf(
            "keyguardpasswordview", "keyguardsecpasswordview",
            "keyguardpatternview", "keyguardsecpatternview",
            "keyguardsimpinview", "keyguardsimpukview",
            "keyguardsecsimpinview", "keyguardsecsimpukview",
            "keyguardbouncer", "keyguardbouncerview", "keyguardbouncercontainer",
            "keyguardsecuritycontainer", "keyguardsecsecuritycontainer",
            "keyguardsecurityviewflipper", "primarybouncer", "primarybouncerview",
            "bouncerview", "keyguardsecuritycontainercontroller"
        )
        val lockReturnClasses = setOf("keyguardstatusview", "keyguardclockswitch")
    }
}
