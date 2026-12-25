# PocketPaper32 ProGuard / R8 rules
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class com.pocketpaper32.data.model.** { *; }
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**
