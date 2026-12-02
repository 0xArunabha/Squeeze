-dontwarn javax.lang.model.element.Modifier
-keepattributes *Annotation*
-keep @org.junit.runner.RunWith class * { *; }
-keepclassmembers class * {
    @org.junit.Test <methods>;
    @org.junit.Before <methods>;
    @org.junit.After <methods>;
    @org.junit.Rule <fields>;
    @org.junit.Rule <methods>;
}
