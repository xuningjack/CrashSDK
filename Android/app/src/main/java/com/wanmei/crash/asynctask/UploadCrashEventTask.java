package com.wanmei.crash.asynctask;

import android.content.Context;
import android.os.AsyncTask;

import com.pwrd.google.gson.reflect.TypeToken;
import com.wanmei.crash.init.JCrashInstallationLocal;

import org.json.JSONException;
import org.json.JSONObject;
import org.stenerud.kscrash.JCrash;
import com.wanmei.crash.bean.CrashEvent;
import com.wanmei.crash.bean.DeviceInfo;
import com.wanmei.crash.bean.UploadInfoResult;
import com.wanmei.crash.db.DBManager;
import com.wanmei.crash.net.Downloader;
import com.wanmei.crash.utils.CrashEventUtils;
import com.wanmei.crash.utils.GsonUtils;
import com.wanmei.crash.utils.LogUtils;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static com.wanmei.crash.common.Constant.CrashType.NATVIE_CRASH;


/**
 * 上传crash日志的异步任务
 * 完美世界
 * @Author Jack
 * @Date 2017/11/17 10:38
 * @Copyright:wanmei.com Inc. All rights reserved.
 */
public class UploadCrashEventTask extends AsyncTask<Void, Void, UploadInfoResult> {

    private Context mContext;
    private Downloader mDownloader;
    private final String TAG = "UploadCrashEventTask";
    private List<CrashEvent> mList;



    public UploadCrashEventTask(Context mContext) {
        this.mContext = mContext;
        mDownloader = new Downloader(mContext);
    }

    @Override
    protected UploadInfoResult doInBackground(Void[] objects) {
        LogUtils.d(TAG, "UploadCrashEventTask------------doInBackground");
        //获取java虚拟机的异常
        DBManager manager = DBManager.getInstance(mContext);
        DeviceInfo deviceInfo = manager.getFirstDevice();
        LogUtils.d(TAG, "UploadCrashEventTask device -------- " + deviceInfo);
        try {
            mList = manager.getAllJavaCrashEvents();
        } catch (SQLException e) {
            e.printStackTrace();
        }

        //获取底层的crash日志列表
        List<JSONObject> nativeCrashList = JCrash.INSTANCE.getAllNativeReports();
        if(nativeCrashList != null){
            LogUtils.d(TAG, "nativeCrashList ------ " + nativeCrashList);
            if(mList == null){
                mList = new ArrayList<CrashEvent>();
            }
            if(nativeCrashList.size() > 0){   //拼接有效的native crash日志
                mList.addAll(getNativeCrashEventFromJSONList(nativeCrashList));
            }
        }else{
            LogUtils.d(TAG, "crash native crash list ----  is null!!!");
        }

        if(mList == null || mList.size() == 0){
            LogUtils.e(TAG, "crash event list ----  is null!!!");
            return null;
        }else{
            LogUtils.d(TAG, "crash event list ---- " + GsonUtils.convertJson(mList));
            return mDownloader.uploadCrashEvent(deviceInfo, mList);
        }
    }

    @Override
    protected void onPostExecute(UploadInfoResult uploadInfoResult) {
        super.onPostExecute(uploadInfoResult);
        if(uploadInfoResult != null && uploadInfoResult.getResult() == 0){
            LogUtils.e(TAG, "---------上传Crash Log成功！！！");
            new DeleteCrashEventTask(mContext, mList).execute();
        }else{
            LogUtils.e(TAG, "---------上传Crash Log失败！！！");
        }
    }

    /**
     * 获取底层CrashEvent的日志列表
     * @param nativeCrashList
     * @return 若不存在，返回null
     */
    private List<CrashEvent> getNativeCrashEventFromJSONList(List<JSONObject> nativeCrashList){
        List<CrashEvent> result = new ArrayList<CrashEvent>();
        if(nativeCrashList != null && nativeCrashList.size() > 0){
            for(JSONObject jsonObject : nativeCrashList){
                LogUtils.d(TAG, "jsonObject ------ " + jsonObject);
                if(jsonObject != null){
                    String taskId = String.valueOf(JCrashInstallationLocal.INSTANCE.getTaskId());
                    String appId = String.valueOf(JCrashInstallationLocal.INSTANCE.getAppId());
                    String taskVersion = JCrashInstallationLocal.INSTANCE.getTaskVersion();
                    String channel = JCrashInstallationLocal.INSTANCE.getChannel();

                    CrashEvent crashEvent = CrashEventUtils.encapsulateCrashEvent(mContext,
                            null, taskId, appId, taskVersion, channel);
                    crashEvent.setLogType(NATVIE_CRASH);
                    crashEvent.setExceptionThreadStack(jsonObject.toString());
                    JSONObject crashObj = null, errorObj = null;
                    try {
                        crashObj = jsonObject.getJSONObject("crash");
                        if(crashObj != null){
                            errorObj = crashObj.getJSONObject("error");
                        }
                    } catch (JSONException e) {
                        LogUtils.e(TAG, "getCrashEventFromJSONList json decode ---------- error");
                        e.printStackTrace();
                    }
                    if(errorObj != null){
                        crashEvent.setExceptionSummary(errorObj.toString());
                    }else{
                        LogUtils.e(TAG, "getCrashEventFromJSONList errorObj is ----------- null!!!");
                    }
                    LogUtils.d(TAG, "crashEvent ---------- " + GsonUtils.toJson(crashEvent, new TypeToken<CrashEvent>(){}.getType()));
                    result.add(crashEvent);
                }else{
                    LogUtils.e(TAG, "getCrashEventFromJSONList jsonObject is ---------- null!!!");
                }
            }
        }
        LogUtils.d(TAG, "getCrashEventFromJSONList -------- " + GsonUtils.convertJson(result));
        return result;
    }

}
