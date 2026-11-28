package com.iotcom.commonsdk.login;

public interface ILoginListener {
    void onGetDevP2PInfo(String info);
    void onLoginResult(int result, String info, int errCode);
    void onNetSDKDisconnect(String info);
    void onNetSDKEventTrackInfo(int type, String info, int code);
    void onP2PICELogInfo(String info, int len);
    void onP2PLogInfo(String info, int len);
}
