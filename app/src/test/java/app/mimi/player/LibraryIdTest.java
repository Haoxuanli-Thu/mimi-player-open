package app.mimi.player;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class LibraryIdTest {
    @Test public void persistedIdsRemainLowercaseUtf8Sha256Prefixes() {
        assertEquals("e3b0c44298fc1c149afbf4c8", LibraryStore.id(""));
        assertEquals("ba7816bf8f01cfea414140de", LibraryStore.id("abc"));
        assertEquals("d85d2ef7c5b76d871fb897c6", LibraryStore.id("耳边・作品🎧"));
        assertEquals("7f35852e1be5067bf17fc86f", LibraryStore.audioFingerprint(
                LibraryStore.obj("uri", "file:///converted.flac", "originalUri", "file:///test.dsf",
                        "size", 42, "modified", 122)));
    }
}
