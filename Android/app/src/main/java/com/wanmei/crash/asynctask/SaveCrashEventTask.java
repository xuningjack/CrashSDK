package com.wanmei.crash.asynctask;

import android.content.Context;
import android.os.AsyncTask;
import android.text.TextUtils;
import android.util.Log;

import com.pwrd.google.gson.reflect.TypeToken;

import com.wanmei.crash.bean.CrashEvent;
import com.wanmei.crash.db.DBManager;
import com.wanmei.crash.utils.CrashEventUtils;
import com.wanmei.crash.utils.GsonUtils;
import com.wanmei.crash.utils.LogUtils;


/**
 * 保存Crash事件（JAVA虚拟机异常）统计打点，程序启动时发送
 *
 * @author Jack
 */
public class SaveCrashEventTask extends AsyncTask<Void, Void, Void> {

    private static final String TAG = "SaveEventTask";
    private Context mContext;
    private int mTaskId;
    private String mAppId, mTaskVersion, mChannel;
    /**
     * 已经带有logType exception_summary exception_thread_stack信息的事件
     */
    private CrashEvent mCrashEvent;


    /**
     * 初始化crash异常类
     *
     * @param context
     * @param crashEvent 不能为空
     */
    public SaveCrashEventTask(Context context, CrashEvent crashEvent, int taskId,
                              int appId, String taskVersion, String channel) {
        if (context == null) {
            throw new NullPointerException("context can't be null");
        } else {
            mContext = context.getApplicationContext();
        }
        if (crashEvent == null) {
            throw new NullPointerException("event can't be null");
        } else {
            mCrashEvent = crashEvent;
        }
        if (taskId == 0) {
            throw new RuntimeException("taskId cannot be 0!");
        } else {
            mTaskId = taskId;
        }
        if (appId == 0) {
            throw new RuntimeException("appId cannot be 0!");
        } else {
            mAppId = String.valueOf(appId);
        }
        if (TextUtils.isEmpty(taskVersion)) {
            throw new RuntimeException("taskVersion cannot be null!");
        } else {
            mTaskVersion = taskVersion;
        }
        if (TextUtils.isEmpty(channel)) {
            throw new RuntimeException("channel cannot be null!");
        } else {
            mChannel = channel;
        }
    }


    @Override
    protected Void doInBackground(Void... params) {
        //封装成event对象保存到本地数据库
        LogUtils.e(TAG, "SaveCrashEventTask------------doInBackground");
        mCrashEvent = CrashEventUtils.encapsulateCrashEvent(mContext, mCrashEvent,
                String.valueOf(mTaskId), mAppId, mTaskVersion, mChannel);

        LogUtils.d(TAG, "before saveCrashEvent --------- " + mCrashEvent);
        boolean flag = DBManager.getInstance(mContext).saveCrashEvent(mCrashEvent);
        if (!flag) {   //不成功就再存一次
            LogUtils.e(TAG, "DfgaSDK save crash event error!----------" +
                    GsonUtils.toJson(mCrashEvent, new TypeToken<CrashEvent>(){}.getType()));
            DBManager.getInstance(mContext).saveCrashEvent(mCrashEvent);
        } else {  //成功
            LogUtils.d(TAG, "DfgaSDK save crash event success----------" +
                    GsonUtils.toJson(mCrashEvent, new TypeToken<CrashEvent>(){}.getType()));
        }
        return null;
    }


    @Override
    protected void onPostExecute(Void aVoid) {
        super.onPostExecute(aVoid);
        Log.e(TAG, "dealWithCrash summary----------" + mCrashEvent.getExceptionSummary());
        Log.e(TAG, "dealWithCrash detail----------" + mCrashEvent.getExceptionThreadStack());
    }


}
