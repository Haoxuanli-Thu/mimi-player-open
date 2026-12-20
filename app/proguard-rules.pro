# JNI callbacks resolve these upstream classes/methods by their original names.
# Preserve the complete media bindings, including video APIs.
-keep class org.videolan.libvlc.** { *; }
-keep class com.arthenica.ffmpegkit.** { *; }
-keep class me.zhanghai.android.libarchive.** { *; }

-keepattributes RuntimeVisibleAnnotations,AnnotationDefault,Signature,InnerClasses,EnclosingMethod
