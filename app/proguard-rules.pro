# The release build leaves out library code that Aura never calls. Names stay as they are, so error reports remain readable
# and nothing that is looked up by name breaks.
-dontobfuscate
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable

# Aura's own classes stay whole: they are small next to the libraries.
-keep class com.aura.agent.** { *; }

# signs the games built on the phone; reads its ASN.1 classes by reflection
-keep class com.android.apksig.** { *; }

# annotations that only exist while compiling
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.jspecify.annotations.**
