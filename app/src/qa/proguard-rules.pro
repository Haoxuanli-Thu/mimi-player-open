# MainActivity loads the QA installer by class name and invokes this exact static method.
-keep class app.mimi.player.QaLibraryFixture {
    public static void install(android.content.Context, app.mimi.player.LibraryStore);
}

# AndroidJUnitRunner calls the tracing facade from the target APK before any Activity starts.
-keep class androidx.tracing.** { *; }

# These QA entry points are called from the separately minified instrumentation APK.
-keep class app.mimi.player.ui.shell.FieldReplayProbe { *; }
-keep class app.mimi.player.ui.shell.FieldReplayProbe$Companion { *; }
-keep class app.mimi.player.field.render.FieldReplayFrame { *; }
-keep class app.mimi.player.field.render.FieldFrame { *; }
-keep class app.mimi.player.field.render.FieldSelection { *; }
-keepclassmembers class app.mimi.player.field.render.FieldRenderer {
    public *** snapshot();
    public void setManualFrameClock(boolean);
}
-keep interface androidx.compose.ui.platform.ViewRootForTest { *; }

# instrumentation-abi.pro retains the wider app/test boundary from the actual APK pair.
