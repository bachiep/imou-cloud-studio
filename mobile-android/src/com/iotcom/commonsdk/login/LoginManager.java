package com.iotcom.commonsdk.login;

public class LoginManager {
    public static native String getP2PTraversalReportData(String sn, String pid);
    public static native boolean initNetSDK();
    private static native boolean jniAddDevices(String jsonArray);
    public static native String jniAddress2Ip(String addr);
    public static native String jniAddress2IpEx(String addr);
    private static native void jniConfigPacket();
    private static native boolean jniDelAllDevices();
    private static native boolean jniDelDevices(String jsonArray);
    private static native boolean jniDisConnectAll();
    private static native long jniGetNetSDKHandler(String sn, int cid, boolean b);
    public static native int jniGetNetIPType();
    private static native int jniGetP2PLinkType(String sn, String pid);
    private static native int jniGetP2PPort(String json, int timeout);
    public static native int jniGetP2PPortAndState(String json, int[] stateAndCost, int timeout, int[] p2pCount);
    private static native int jniGetP2PPortEX(String json, int timeout, int flag);
    private static native int jniGetP2PState(String key);
    private static native int jniGetUpgradePort(String sn, int a, int b);
    private static native boolean jniInit(String ip, int port, String user, String pwd, boolean isHttps);
    public static native boolean jniInitAHEncryptService(String a, String b, String c);
    public static native void jniInitNetWorkComponent();
    public static native boolean jniInitP2PServerAfterSDKEx(String token, String authKey, String ip, int port, String user, String pwd, boolean isHttps);
    public static native void jniInitP2PSeverAfterSDK(String ip, int port, String user, String pwd, boolean isHttps);
    public static native boolean jniInitSDK(String json);
    public static native boolean jniInitSDK2(String json);
    private static native void jniNotifyConnectionChange();
    private static native void jniNotifyLoginResult(String res);
    public static native int jniP2PState(String key);
    private static native boolean jniReConnectAll();
    public static native void jniSetApplicationStartTime();
    private static native void jniSetListener(ILoginListener listener);
    private static native void jniSetLogLevel(int level);
    public static native void jniSetLogReportConfig(int a, int b);
    private static native void jniSetMaxDeviceNum(int max);
    private static native void jniSetNetSDKLogin(INetsdkLogin login);
    private static native boolean jniSetSessionInfo(short a, String b, short c, String d, String e);
    private static native long jniTryNetSDKConnect(String sn, int cid, boolean b, int[] err);
    private static native void jniUnInit();
    public static native void jniUpdateP2PUsernamePwd(String user, String pwd);
    private static native String jnigetDevLogInfo(String sn);
    private static native int jnigetDevState(String sn);
    private static native int jnigetErrNo(String sn);

    public static void setListener(ILoginListener listener) {
        jniSetListener(listener);
    }

    public static void setMaxDeviceNum(int max) {
        jniSetMaxDeviceNum(max);
    }

    public static void setLogLevel(int level) {
        jniSetLogLevel(level);
    }

    public static boolean addDevices(String jsonArray) {
        return jniAddDevices(jsonArray);
    }

    public static boolean delDevices(String jsonArray) {
        return jniDelDevices(jsonArray);
    }

    public static boolean delAllDevices() {
        return jniDelAllDevices();
    }

    public static boolean reConnectAll() {
        return jniReConnectAll();
    }

    public static int getP2PState(String key) {
        return jniGetP2PState(key);
    }

    public static int getP2PPort(String json, int timeout) {
        return jniGetP2PPort(json, timeout);
    }

    public static int getP2PLinkType(String sn, String pid) {
        return jniGetP2PLinkType(sn, pid);
    }

    public static String getDevLogInfo(String sn) {
        return jnigetDevLogInfo(sn);
    }

    public static int getDevState(String sn) {
        return jnigetDevState(sn);
    }

    public static int getErrNo(String sn) {
        return jnigetErrNo(sn);
    }
}
