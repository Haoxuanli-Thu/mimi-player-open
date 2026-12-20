package app.mimi.player;

import android.content.Context;

/** Settings-facing route tiers. The library class stays package-private. */
public final class RemoteQuality {
    private RemoteQuality() {}

    public static int forRoute(Context context, String route) {
        return RemoteLibrary.get(context).qualityFor(route);
    }

    public static void cycle(Context context, String route) {
        RemoteLibrary.get(context).cycleQuality(route);
    }
}
