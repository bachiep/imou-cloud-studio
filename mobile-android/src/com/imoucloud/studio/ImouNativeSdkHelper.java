package com.imoucloud.studio;

/**
 * Runtime loader & bridge for bundled native Imou/Dahua ARM64 SDK libraries
 * (libCommonLog.so, libCommonSDK.so, libnetsdk.so, libhwdec.so).
 * Zero embedded personal credentials — uses user's own Serial + Safety Code at runtime.
 */
public final class ImouNativeSdkHelper {
    private static volatile boolean initialized = false;
    private static volatile boolean loadedOk = false;
    private static volatile String loadDetail = "Not initialized";

    public static synchronized boolean ensureLoaded() {
        if (initialized) return loadedOk;
        initialized = true;
        try {
            System.loadLibrary("c++_shared");
            System.loadLibrary("CommonLog");
            System.loadLibrary("netsdk");
            System.loadLibrary("CommonSDK");
            loadedOk = true;
            loadDetail = "Native Imou P2P SDK READY (arm64-v8a)";
        } catch (Throwable t) {
            loadedOk = false;
            loadDetail = "Native SDK unavailable: " + t.getMessage();
        }
        return loadedOk;
    }

    public static String getStatusText() {
        ensureLoaded();
        return loadDetail;
    }
}
