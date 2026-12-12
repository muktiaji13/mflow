-keep class com.mukutist.mflow.nativebridge.** { *; }
-keepclassmembers class com.mukutist.mflow.nativebridge.MFlowCoreBridge {
    native <methods>;
}
-keep class com.mukutist.mflow.model.** { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
