package io.nekohasekai.sagernet.bg;

import android.content.ClipData;
import android.content.ClipboardManager;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowClipboardManager;

/**
 * Extends {@link ShadowClipboardManager} so tests can deterministically trigger
 * a {@link RuntimeException} from {@code setPrimaryClip} (e.g. IPC failure).
 */
@Implements(ClipboardManager.class)
public class ShadowThrowingClipboard extends ShadowClipboardManager {
    public static volatile boolean throwOnSet = false;

    public static void reset() {
        throwOnSet = false;
    }

    @Implementation
    @Override
    protected void setPrimaryClip(ClipData clip) {
        if (throwOnSet) {
            throw new SecurityException("clipboard denied");
        }
        super.setPrimaryClip(clip);
    }
}
