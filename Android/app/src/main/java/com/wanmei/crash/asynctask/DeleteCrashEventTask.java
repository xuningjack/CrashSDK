package com.wanmei.crash.asynctask;

import android.content.Context;
import android.os.AsyncTask;

import org.stenerud.kscrash.JCrash;
import com.wanmei.crash.bean.CrashEvent;
import com.wanmei.crash.db.DBManager;
import com.wanmei.crash.utils.LogUtils;

import java.util.List;




/**
 * 删除已经成功上传日志的异步任务
 * 完美世界
 * @Author Jack
 * @Date 2017/11/20 20:11
 * @Copyright:wanmei.com Inc. All rights reserved.
 */
public class DeleteCrashEventTask extends AsyncTask<Void, Void, Boolean> {

    private Context mContext;
    private List<CrashEvent> mList;
    private final String TAG = "DeleteCrashEventTask";



    public DeleteCrashEventTask(Context mContext, List<CrashEvent> mList) {
        this.mContext = mContext;
        this.mList = mList;
    }

    @Override
    protected Boolean doInBackground(Void... voids) {
        Boolean result = null;
        if(mContext != null && mList != null && mList.size() > 0){
            DBManager manager = DBManager.getInstance(mContext);
            result = manager.deleteUploadedEvents(mList);
            //删除本地native层的异常记录
            JCrash.INSTANCE.deleteAllReports();
        }
        return result;
    }

    @Override
    protected void onPostExecute(Boolean result) {
        if(result != null && result){
            LogUtils.d(TAG, "deleteUploadedEvents------success");
        }else{
            LogUtils.e(TAG, "deleteUploadedEvents------fail");
        }
    }
}
