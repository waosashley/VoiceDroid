package io.github.waosashley.voicedroid.system

import java.io.File

/** [active] is switched on from HookEntry when the framework has loaded the module. */
object ModuleStatus {
    @JvmField @Volatile var active = false

    /** Folder the framework lets the hooked apps read. Null until the module is active. */
    @JvmField @Volatile var sharedDir: File? = null
}
