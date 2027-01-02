package io.nekohasekai.sagernet.bg;

import android.app.Notification;
import android.app.Service;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowService;

/**
 * Extends {@link ShadowService} so tests can deterministically throw from
 * {@code Service.startForeground} (which is {@code final} in Android SDK).
 */
@Implements(Service.class)
public class ShadowThrowingService extends ShadowService {
    public static volatile boolean throwOnStartForeground = false;

    public static void reset() {
        throwOnStartForeground = false;
    }

    @Implementation
    @Override
    protected void startForeground(int id, Notification notification) {
        if (throwOnStartForeground) {
            throw new SecurityException("fgs denied");
        }
        super.startForeground(id, notification);
    }

    @Implementation
    @Override
    protected void startForeground(int id, Notification notification, int foregroundServiceType) {
        if (throwOnStartForeground) {
            throw new SecurityException("fgs denied");
        }
        super.startForeground(id, notification, foregroundServiceType);
    }
}
