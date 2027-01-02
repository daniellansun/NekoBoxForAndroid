package io.nekohasekai.sagernet.bg;

import moe.matsuri.nb4a.hevtun.HevTunNative;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

/**
 * Intercepts JNI calls on {@link HevTunNative} so {@code HevTunRuntime}'s
 * default native lambdas can be exercised deterministically without a host
 * {@code libhev-socks5-tunnel.so}.
 */
@Implements(HevTunNative.class)
public class ShadowHevTunNative {
    public static volatile boolean startResult = true;
    public static volatile boolean runningResult = false;
    public static volatile int startCalls = 0;
    public static volatile int stopCalls = 0;
    public static volatile int isRunningCalls = 0;
    public static volatile String lastConfigPath = null;
    public static volatile int lastFd = -1;

    public static void reset() {
        startResult = true;
        runningResult = false;
        startCalls = 0;
        stopCalls = 0;
        isRunningCalls = 0;
        lastConfigPath = null;
        lastFd = -1;
    }

    @Implementation
    protected static void __staticInitializer__() {
        // Skip System.loadLibrary when exercising HevTunRuntime's default lambdas;
        // HevTunNative.<clinit> itself is tested directly via ClassLoader.findLibrary.
    }

    @Implementation
    protected static boolean TProxyStartService(String configPath, int fd) {
        startCalls++;
        lastConfigPath = configPath;
        lastFd = fd;
        return startResult;
    }

    @Implementation
    protected static boolean TProxyStopService() {
        stopCalls++;
        return true;
    }

    @Implementation
    protected static boolean TProxyIsRunning() {
        isRunningCalls++;
        return runningResult;
    }

    @Implementation
    protected static long[] TProxyGetStats() {
        return new long[]{0L, 0L, 0L, 0L};
    }
}
