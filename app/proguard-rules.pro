-keepattributes *Annotation*, InnerClasses
-keepclassmembers @kotlinx.serialization.Serializable class io.github.dobdaniel1.merchantpos.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
