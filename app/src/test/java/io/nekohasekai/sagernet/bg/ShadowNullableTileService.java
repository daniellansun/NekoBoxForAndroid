package io.nekohasekai.sagernet.bg;

import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;

/**
 * Standalone shadow for {@link TileService} supporting both null and non-null
 * {@link Tile} instances as well as lock-screen state transitions.
 */
@Implements(TileService.class)
public class ShadowNullableTileService {
    public static volatile boolean returnNullTile = false;
    public static volatile boolean locked = false;

    private Tile tile;

    public static void reset() {
        returnNullTile = false;
        locked = false;
    }

    @Implementation
    protected Tile getQsTile() {
        if (returnNullTile) return null;
        if (tile == null) {
            tile = Shadow.newInstanceOf(Tile.class);
        }
        return tile;
    }

    @Implementation
    protected boolean isLocked() {
        return locked;
    }

    @Implementation
    protected void unlockAndRun(Runnable runnable) {
        locked = false;
        if (runnable != null) runnable.run();
    }
}
