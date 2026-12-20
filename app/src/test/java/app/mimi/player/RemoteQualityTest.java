package app.mimi.player;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class RemoteQualityTest {
    private SharedPreferences prefs;
    private RemoteLibrary library;

    @Before public void clearTiers() {
        Context context = ApplicationProvider.getApplicationContext();
        prefs = context.getSharedPreferences("remote-library", Context.MODE_PRIVATE);
        prefs.edit().remove("quality.局域网").remove("quality.Tailscale").remove("quality.VPS").commit();
        library = RemoteLibrary.get(context);
    }

    @Test public void defaultsAndCyclesEachRoute() {
        assertEquals(0, library.qualityFor("局域网"));
        assertEquals(320, library.qualityFor("Tailscale"));
        assertEquals(320, library.qualityFor("VPS"));
        library.cycleQuality("局域网");
        assertEquals(320, library.qualityFor("局域网"));
        assertEquals(320, library.qualityFor("Tailscale"));
        library.cycleQuality("VPS");
        assertEquals(192, library.qualityFor("VPS"));
        library.cycleQuality("VPS");
        assertEquals(128, library.qualityFor("VPS"));
        library.cycleQuality("VPS");
        assertEquals(0, library.qualityFor("VPS"));
        library.cycleQuality("VPS");
        assertEquals(320, library.qualityFor("VPS"));
    }

    @Test public void rejectsStoredTierOutsideTheContract() {
        prefs.edit().putInt("quality.VPS", 64).commit();
        assertEquals(320, library.qualityFor("VPS"));
        prefs.edit().putInt("quality.局域网", 96).commit();
        assertEquals(0, library.qualityFor("局域网"));
    }

    @Test public void withQualityAppendsOnlyLossyTiers() {
        assertEquals("/v1/files/abc?v=1", RemoteLibrary.withQuality("/v1/files/abc?v=1", 0));
        assertEquals("/v1/files/abc?v=1&q=320", RemoteLibrary.withQuality("/v1/files/abc?v=1", 320));
        assertEquals("/v1/files/abc?q=192", RemoteLibrary.withQuality("/v1/files/abc", 192));
        assertEquals("/v1/files/abc?q=128", RemoteLibrary.withQuality("/v1/files/abc?q=128", 128));
        assertEquals("/v1/files/abc", RemoteLibrary.withQuality("/v1/files/abc", 64));
    }
}
