// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import app.chronotif.core.Appearance

/** Which phone's shade Stock copies (ADR 0035). */
object SystemLook {
    /**
     * HyperOS's major version, or null on any other system. A system update reboots the phone,
     * so it's read once per process.
     */
    val hyperOs: Int? by lazy {
        Appearance.hyperOs(
            runCatching {
                Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                    .invoke(null, "ro.mi.os.version.name") as String
            }.getOrNull(),
        )
    }
}
