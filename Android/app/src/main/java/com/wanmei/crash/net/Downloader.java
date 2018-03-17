package com.wanmei.crash.net;

import android.content.Context;
import android.text.TextUtils;

import com.pwrd.google.gson.reflect.TypeToken;

import com.wanmei.crash.bean.CrashEvent;
import com.wanmei.crash.bean.CrashLog;
import com.wanmei.crash.bean.DeviceInfo;
import com.wanmei.crash.bean.UploadInfoResult;
import com.wanmei.crash.utils.GsonUtils;
import com.wanmei.crash.utils.LogUtils;
import com.wanmei.crash.utils.PreferenceUtils;

import java.util.List;


/**
 * 网络请求工具类
 * @author Jack
 */
public class Downloader {

    private final static String TAG = "Downloader";
    private HttpConnection mHttpConnection;
    private Context mContext;



    public Downloader(Context context) {
        if (null == context) {
            return;
        }
        mHttpConnection = new HttpConnection();
        mContext = context.getApplicationContext();
    }

    /**
     * 上传crash事件到log.wanmei.com
     *
     * @param deviceInfo
     * @param events
     * @return
     */
    public UploadInfoResult uploadCrashEvent(DeviceInfo deviceInfo, List<CrashEvent> events) {
        LogUtils.d(TAG, "uploadCrashEvent deviceInfo----------" + deviceInfo);
        String cdn = PreferenceUtils.getInstance(mContext).getUploadURL();
        UploadInfoResult result = null;
        if (!TextUtils.isEmpty(cdn)) {
            PreferenceUtils.getInstance(mContext).updateUploadURL();
            LogUtils.d(TAG, "uploadCrashEvent events----------" + events);
            result = uploadCrashEvent(deviceInfo, events, cdn, true);
            if (result == null || result.getResult() != 0) {  //上传失败重传
                cdn = PreferenceUtils.getInstance(mContext).getUploadURL();
                result = uploadCrashEvent(deviceInfo, events, cdn, true);
            }
        }
        return result;
    }


    /**
     * 上传crash event
     * @param deviceInfo
     * @param events
     * @param url
     * @param isGzip
     * @return
     */
    public UploadInfoResult uploadCrashEvent(DeviceInfo deviceInfo, List<CrashEvent> events,
                                             String url, boolean isGzip) {
        if (events == null) {
            LogUtils.d(TAG, "uploadEventNetCheck uploadDeviceInfo--paramsStr----deviceinfo null");
            return null;
        }else if(events.size() == 0){
            LogUtils.d(TAG, "uploadEventNetCheck uploadDeviceInfo--paramsStr----events.size() 0");
            return null;
        }else{
            CrashLog crashLog = new CrashLog(deviceInfo, events);
            LogUtils.d(TAG, " url = " + url);
            String infoString = GsonUtils.toJson(crashLog, new TypeToken<CrashLog>() {}.getType());
            LogUtils.d(TAG, "uploadEventNormal--paramsStr : " + infoString);   //todo 现在key value带有\"因为CrashLog中是String
            return uploadCrashEvent(url, infoString, new TypeToken<UploadInfoResult>() {}, isGzip);
        }
    }


    /**
     * 上传 普通的打点日志or网络监控正常的日志 到指定服务器
     * @param url
     * @param paramsStr
     * @param typeToken
     * @param isGzip
     * @return
     */
    private UploadInfoResult uploadCrashEvent(String url, String paramsStr,
                                              TypeToken<UploadInfoResult> typeToken,
                                              boolean isGzip) {
        UploadInfoResult result = new UploadInfoResult();
        LogUtils.d(TAG, "uploadCrashEvent paramsStr---------上传crash日志正常事件：" + paramsStr);
        String jsonStr = getUploadResultContent(url, paramsStr, HttpRequest.METHOD_POST, isGzip);
        if (TextUtils.isEmpty(jsonStr)) {
            return null;
        }
        try {
            result = JsonHelper.getResultBean(jsonStr, typeToken);
            LogUtils.d(TAG, "uploadCrashEvent result---------" + result);
        } catch (Exception e) {
            LogUtils.e(TAG, "uploadCrashEvent fail---------" + e.getMessage());
        }
        return result;
    }

    /**
     * 获取网络请求结果
     *
     * @param url
     * @param paramsStr
     * @param method
     * @return
     */
    private String getUploadResultContent(String url, String paramsStr, short method, boolean isGzip) {
        HttpRequest request = new HttpRequest(url == null ? "" : url, method, paramsStr);
        return mHttpConnection.getUploadContent(mContext, request, isGzip, null, true);
    }

}
