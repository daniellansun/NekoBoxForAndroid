package libcore;

/** Compile-only stand-in for gomobile {@code libcore.BoxInstance}. */
public final class BoxInstance {
    public void start() throws Exception {}

    public void close() throws Exception {}

    public static volatile int sleepCalls;
    public static volatile int wakeCalls;
    public static volatile String lastSelectedOutbound;

    public void sleep() {
        sleepCalls++;
    }

    public void wake() {
        wakeCalls++;
    }

    public void setAsMain() {}

    public void setV2rayStats(String outbounds) {}

    /**
     * Tests raise this when they need a non-zero delta. The gomobile method
     * in {@code libcore.aar} does not use this field.
     */
    public static volatile long stats;
    public static volatile Long uplinkStats;
    public static volatile Long downlinkStats;

    public long queryStats(String tag, String direct) {
        if ("uplink".equals(direct)) {
            Long up = uplinkStats;
            if (up != null) return up;
        } else if ("downlink".equals(direct)) {
            Long down = downlinkStats;
            if (down != null) return down;
        }
        return stats;
    }

    public boolean selectOutbound(String tag) {
        lastSelectedOutbound = tag;
        return true;
    }
}
