# PdfBox-Android ships consumer keep rules for SecurityHandler and documentinterchange;
# suppress desktop AWT / ImageIO / BouncyCastle optional reference warnings.
-dontwarn com.tom_roush.pdfbox.**
-dontwarn com.tom_roush.fontbox.**
-dontwarn org.bouncycastle.**
-dontwarn javax.imageio.**
-dontwarn java.awt.**

# R8 full mode strips zero-arg <init>() on reflection-instantiated ML Kit registrars
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    <init>();
    java.util.List getComponents();
}
-keep class com.google.mlkit.common.internal.** { *; }
-keep class com.google.mlkit.vision.common.internal.** { *; }
-keep class com.google.mlkit.vision.text.internal.** { *; }
-keep class com.google.mlkit.vision.text.bundled.common.** { *; }
