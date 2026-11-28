package com.iotcom.commonsdk.play;

import android.view.Surface;
import com.lc.common.play.IPlayListener;

/**
 * JNI wrapper for libCommonSDK.so PlayManager.
 * Pruned to ONLY the 32 JNI native methods verified exported by libCommonSDK.so.
 */
public class PlayManager {
    private long mHandle = createObject();

    private static native void createPlayer(String json, long handle);
    private static native long createObject();
    private static native void destroyObject(long handle);
    private static native int enableFishEye(boolean enable, long handle);
    private static native boolean isRecording(long handle);
    private static native boolean isStreamPlayed(long handle);
    private static native void onViewSizeChange(int width, int height, long handle);
    private static native int pause(long handle);
    private static native void pauseAsync(long handle);
    private static native int play(long handle);
    private static native void playAsync(long handle);
    private static native int playAudio(long handle);
    private static native void refreshPlayView(long handle);
    private static native int resume(long handle);
    private static native void resumeAsync(long handle);
    private static native void seek(long pos, long handle);
    private static native void setEngine(int engine, long handle);
    private static native int setPlaySpeed(float speed, long handle);
    private static native void setPlayerListener(Object listener, long handle);
    private static native void setStreamCallback(int type, long handle);
    private static native void setSurfaceView(Object surface, long handle);
    private static native int snapPic(String path, long handle);
    private static native int startFishEye(long handle);
    private static native int startRecord(String path, int recordType, long spaceRemain, long handle);
    private static native int stop(long handle);
    private static native void stopAsync(long handle);
    private static native int stopAudio(long handle);
    private static native int stopRecord(long handle);

    public long getHandle() {
        return mHandle;
    }

    public void createPlayer(String json) {
        if (mHandle != 0) {
            createPlayer(json, mHandle);
        }
    }

    public void setEnableHWDecode(boolean enable) {
        if (mHandle != 0) {
            setEngine(enable ? 2 : 1, mHandle);
        }
    }

    public void setPlayerListener(IPlayListener listener) {
        if (mHandle != 0) {
            setPlayerListener((Object) listener, mHandle);
        }
    }

    public void setSurface(Surface surface) {
        if (mHandle != 0) {
            setSurfaceView(surface, mHandle);
        }
    }

    public void onViewSizeChange(int width, int height) {
        if (mHandle != 0) {
            onViewSizeChange(width, height, mHandle);
        }
    }

    public void refreshPlayView() {
        if (mHandle != 0) {
            refreshPlayView(mHandle);
        }
    }

    public int play() {
        return mHandle != 0 ? play(mHandle) : -1;
    }

    public void playAsync() {
        if (mHandle != 0) {
            playAsync(mHandle);
        }
    }

    public int stop() {
        return mHandle != 0 ? stop(mHandle) : -1;
    }

    public void stopAsync() {
        if (mHandle != 0) {
            stopAsync(mHandle);
        }
    }

    public boolean isStreamPlayed() {
        return mHandle != 0 && isStreamPlayed(mHandle);
    }

    public boolean isRecording() {
        return mHandle != 0 && isRecording(mHandle);
    }

    public int snapPic(String path) {
        return mHandle != 0 ? snapPic(path, mHandle) : -1;
    }

    public int startRecord(String path, int recordType, long spaceRemain) {
        return mHandle != 0 ? startRecord(path, recordType, spaceRemain, mHandle) : -1;
    }

    public int stopRecord() {
        return mHandle != 0 ? stopRecord(mHandle) : -1;
    }

    public int playAudio() {
        return mHandle != 0 ? playAudio(mHandle) : -1;
    }

    public int stopAudio() {
        return mHandle != 0 ? stopAudio(mHandle) : -1;
    }

    public int setPlaySpeed(float speed) {
        return mHandle != 0 ? setPlaySpeed(speed, mHandle) : -1;
    }

    public void setStreamCallback(int type) {
        if (mHandle != 0) {
            setStreamCallback(type, mHandle);
        }
    }

    /**
     * Intentionally a documented no-op: the 4 underlying native setters
     * (setReuseDecoder, setMaxResolution, setPlayerBufferUpperLimit, setSaveStreamFlag)
     * are not exported by libCommonSDK.so. Kept for source compatibility.
     */
    public void configureLowMemory(
        boolean reuseDecoder,
        int maxWidth,
        int maxHeight,
        int bufferLimitBytes,
        boolean saveStream
    ) {
        // No-op: native symbols absent in libCommonSDK.so
    }

    /**
     * Intentionally a documented no-op: clearVideoFrame and releaseRenderBuffer
     * are not exported by libCommonSDK.so. Kept for source compatibility.
     */
    public void releaseNativeBuffers() {
        // No-op: native symbols absent in libCommonSDK.so
    }

    public synchronized void destroy() {
        if (mHandle != 0) {
            long h = mHandle;
            mHandle = 0;
            destroyObject(h);
        }
    }
}
