# HyperFonts release rules (R8 / proguard-android-optimize.txt is applied by AGP).
# Keep Compose / Miuix runtime metadata if needed in later milestones.

# JNI entry points must keep their exact class/method names and signatures.
-keep class com.hyper.fonts.instancer.NativeFontInstancer {
    public <methods>;
    native <methods>;
}
