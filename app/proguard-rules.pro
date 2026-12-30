# Entry point named in assets/xposed_init.
-keep class io.github.waosashley.voicedroid.hook.HookEntry { *; }
# Set by name from the hook side.
-keep class io.github.waosashley.voicedroid.system.ModuleStatus { *; }
-keep class io.github.waosashley.voicedroid.audio.NativeDsp { *; }
# Module classes are loaded into other apps: give them a package nobody else can have.
-repackageclasses io.github.waosashley.voicedroid.r
# The code is open: readable names make crash reports useful.
-keepattributes SourceFile,LineNumberTable
