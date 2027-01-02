package libcore;

/** Compile-only stand-in for gomobile {@code libcore.ExchangeContext}. */
public final class ExchangeContext {
    /** Test-only. Null on every production call path; the gomobile class has no such field. */
    public static volatile RuntimeException successFailure;
    public static volatile RuntimeException errnoFailure;
    public volatile Runnable onComplete;
    public volatile String lastSuccess;
    public volatile byte[] lastRawSuccess;
    public volatile int lastErrorCode = -1;
    public volatile int lastErrnoCode = -1;
    public volatile Func cancelCallback;

    public void onCancel(Func callback) {
        cancelCallback = callback;
    }

    public void success(String result) {
        lastSuccess = result;
        RuntimeException failure = successFailure;
        if (failure != null) {
            throw failure;
        }
        Runnable done = onComplete;
        if (done != null) done.run();
    }

    public void rawSuccess(byte[] result) {
        lastRawSuccess = result;
        Runnable done = onComplete;
        if (done != null) done.run();
    }

    public void errorCode(int code) {
        lastErrorCode = code;
        Runnable done = onComplete;
        if (done != null) done.run();
    }

    public void errnoCode(int code) {
        lastErrnoCode = code;
        RuntimeException failure = errnoFailure;
        if (failure != null) {
            errnoFailure = null;
            throw failure;
        }
        Runnable done = onComplete;
        if (done != null) done.run();
    }
}
