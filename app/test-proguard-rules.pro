# Error Prone's compile-time modifier annotation references the JDK compiler enum.
# It is not invoked on Android and this rule applies only to the instrumentation APK.
-dontwarn javax.lang.model.element.Modifier
