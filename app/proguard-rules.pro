# Xscanner release keep rules.
# ML Kit ships its own consumer keep rules inside its AARs; these cover
# our own entry points that are reached from the manifest / intents.
-keep class com.bishalaryal.xscanner.MainActivity { *; }
-keep class com.bishalaryal.xscanner.ShareProvider { *; }
# No reflection, no serialization by class name, no JNI of our own:
# everything else may be renamed/shrunk by R8.
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
