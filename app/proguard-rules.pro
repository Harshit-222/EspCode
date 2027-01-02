# EspCode R8 rules (release builds are minified and resource-shrunk).

# usb-serial-for-android instantiates its drivers reflectively (Class.getConstructor(UsbDevice)),
# which R8 cannot see: without this, USB flashing and the serial monitor break in release builds only.
-keep class com.hoho.android.usbserial.** { *; }

# kotlinx.serialization (the library ships consumer rules too; these are the documented extras).
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class org.espcode.core.** { *** Companion; }
-keepclasseswithmembers class org.espcode.core.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class org.espcode.core.**$$serializer { *; }

# Readable crash reports.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
