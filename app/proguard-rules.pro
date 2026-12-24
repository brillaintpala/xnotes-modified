# xnotes R8 / ProGuard rules.
#
# Release builds run R8 (isMinifyEnabled = true). Almost everything is safe to shrink and rename:
# the app uses no reflection, and the .xnote bundle and JSON stores key off string literals, never
# class or field names. Only the cases below would break, so only they are kept. Keep this list
# tight: broad -keep rules cost APK size and, by pinning names, are the usual reproducibility risk.

# --- PdfBox-Android (com.tom-roush:pdfbox-android) ----------------------------------------------
# PdfBox loads fonts, glyph lists and CMaps reflectively from its own bundled resources, so its
# classes must survive shrinking and keep their names. It also references desktop java.awt / javax
# types that do not exist on Android, on code paths the app never reaches; silence those so R8's
# missing-class checks don't fail the build.
-keep class com.tom_roush.** { *; }
-dontwarn com.tom_roush.**
-dontwarn java.awt.**
-dontwarn javax.**
-dontwarn org.apache.**
-dontwarn org.bouncycastle.**

# --- Persisted model enums ----------------------------------------------------------------------
# Saved enums match on their explicit `id` string (a literal, so R8-safe), but PageSize also falls
# back to Enum.name(). Keep the core enums whole so renaming can never change a name written to, or
# read back from, a saved document — the .xnote format must stay forward/backward compatible.
-keep enum com.xnotes.core.** { *; }

# --- PDFium JNI ---------------------------------------------------------------------------------
# pdf_jni.cpp reads CancelToken.isCancelled by name while a render runs.
-keepclassmembers class com.xnotes.platform.CancelToken { boolean isCancelled; }

# --- NewPipe Extractor (Study Tube) -------------------------------------------------------------
# What NewPipe itself keeps for it. The patterns for "3 years ago" are looked up by name, and Rhino,
# which runs the scripts in YouTube's player, reaches its own classes by reflection and refers to
# desktop Java it does without here. Protobuf reads its messages' fields by name.
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn org.mozilla.javascript.tools.**
-dontwarn jdk.dynalink.**
-dontwarn java.beans.**
# NewPipe ships these with their names intact, and that is the only way they have been tried.
-keepnames class org.schabi.newpipe.extractor.** { *; }
-keepnames class org.jsoup.** { *; }
-keepnames class com.grack.nanojson.** { *; }
-keepnames class com.google.protobuf.** { *; }
