# Entry point named in assets/xposed_init.
-keep class com.waos.voicedroid.hook.HookEntry { *; }
# Set by name from the hook side.
-keep class com.waos.voicedroid.system.ModuleStatus { *; }
-keep class com.waos.voicedroid.audio.NativeDsp { *; }
# Module classes are loaded into other apps: give them a package nobody else can have.
-repackageclasses com.waos.voicedroid.r
# The code is open: readable names make crash reports useful.
-keepattributes SourceFile,LineNumberTable
