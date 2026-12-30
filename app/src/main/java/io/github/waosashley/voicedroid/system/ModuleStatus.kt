package io.github.waosashley.voicedroid.system

/** [active] is switched on from HookEntry when the framework has loaded the module. */
object ModuleStatus {
    @JvmField @Volatile var active = false
}
