# The physical smoke registers its witness across the AndroidTest APK boundary.
-keep,allowoptimization class app.mimi.player.field.ui.FieldPointerAudit {
    public static final app.mimi.player.field.ui.FieldPointerAudit INSTANCE;
    public void setOnDown(kotlin.jvm.functions.Function0);
}
