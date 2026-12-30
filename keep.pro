# What of the Kotlin library nobody uses stays out. Nothing of Lumbre is left out, renamed or rewritten.
-dontobfuscate
-dontoptimize
-keep class app.lumbre.** { *; }
-keepattributes SourceFile,LineNumberTable,InnerClasses,EnclosingMethod
# Notes for editors, which the compiler writes and no phone reads.
-dontwarn org.jetbrains.annotations.NotNull
-dontwarn org.jetbrains.annotations.Nullable
