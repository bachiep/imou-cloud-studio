package com.lc.common.play;

public class IPlayListener {
    public IPlayListener() {
    }

    public void onAssistFrameInfo(String index, String json) {
    }

    public void onAssistFrameInfo(String index, int type, String json) {
    }

    public void onAutoTrackInfo(String index, boolean flag) {
    }

    public void onAudioPlayTime(String index, long time) {
    }

    public void onBadFile(String index) {
    }

    public void onConnectInfoConfig(String index, String requestId, String ip, int port, int type) {
    }

    public void onConnectInfoConfig(String index, String requestId, String ip, int port, long td, long tr) {
    }

    public void onDataAnalysis(int type, String info) {
    }

    public void onDevPassword(String a, String b, String c) {
    }

    public void onDevPasswordStart(String a) {
    }

    public void onEZoomChanged(String index, float scale) {
    }

    public void onFileTime(String index, long beginTime, long endTime) {
    }

    public void onFishEyeInfo(String index, String info) {
    }

    public void onFrameLost(String index) {
    }

    public void onIVSInfo(String index, String ivsInfo, long type, long len, long ext) {
    }

    public void onIVSInfo2(String index, int type, int state) {
    }

    public void onIVSRawInfo(String index, String ivsInfo, long type, long len, long ext) {
    }

    public void onNetStatus(String index, int status) {
    }

    public void onNetworkDisconnected(String index) {
    }

    public void onOriginDataCallback(String index, int a, int b, int c, byte[] data) {
    }

    public void onPassthroughData(String index, byte[] data) {
    }

    public void onPlayBegan(String index) {
    }

    public void onPlayFinished(String index) {
    }

    public void onPlayInfo(String index, String info) {
    }

    public void onPlayPaused(String index) {
    }

    public void onPlayTime(String index, long time) {
    }

    public void onPlayerResult(String index, String code, int type) {
    }

    public void onPlayerTime(String index, long time) {
    }

    public void onProgressStatus(String index, String status) {
    }

    public void onReceiveData(String index, int len) {
    }

    public void onRecordStop(String index, int error) {
    }

    public void onRenderFirstFrame(String index) {
    }

    public void onResolutionChanged(String index, int width, int height) {
    }

    public void onRestfulResponse(String index, int code, String resp) {
    }

    public void onSaveFileError(String index) {
    }

    public void onStreamCallback(String index, byte[] data, int len) {
    }

    public void onStreamLogInfo(String index, String logMessage) {
    }

    public void onTrackInfo(String index, String trackInfo) {
    }
}
