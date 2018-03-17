package com.wanmei.crash.init;

import android.content.Context;
import android.text.TextUtils;
import android.util.Log;

import com.wanmei.anr.AnrManager;

import org.stenerud.kscrash.IDealWithCrash;
import org.stenerud.kscrash.JCrash;
import com.wanmei.crash.asynctask.SaveCrashEventTask;
import com.wanmei.crash.asynctask.SaveDeviceInfoTask;
import com.wanmei.crash.asynctask.UploadCrashEventTask;
import com.wanmei.crash.bean.CrashEvent;
import com.wanmei.crash.bean.DeviceInfo;
import com.wanmei.crash.db.DBManager;
import com.wanmei.crash.utils.AppUtils;
import com.wanmei.crash.utils.DeviceUtils;
import com.wanmei.crash.utils.LogUtils;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

import static com.wanmei.anr.AnrConstant.MAIN_TAG;
import static com.wanmei.anr.AnrConstant.THREAD_TAG;
import static com.wanmei.crash.common.Constant.CrashType.ANR;
import static com.wanmei.crash.common.Constant.CrashType.JAVA_CRASH;





/**
 * 记录crash日志到本地的工具类
 * 完美世界
 * @Author Jack
 * @Date 2017/11/16 10:27
 * @Copyright:wanmei.com Inc. All rights reserved.
 */
public enum JCrashInstallationLocal {

    INSTANCE;

    private JCrash mJCrash;
    private Context mContext;
    private int mTaskId, mAppId;
    private String mTaskVersion, mChannel;
    /**默认的异常处理类*/
    private static Thread.UncaughtExceptionHandler oldUncaughtExceptionHandler;
    /** 默认处理crash的接口 */
    private IDealWithCrash mIDealWithCrash = new IDealWithCrash() {
        @Override
        public void dealWithJavaCrash(Throwable summary, String detail) {
            CrashEvent crashEvent = new CrashEvent(summary.toString(), detail);
            crashEvent.setLogType(JAVA_CRASH);
            //未能正常执行异步任务
            new SaveCrashEventTask(mContext, crashEvent, mTaskId, mAppId, mTaskVersion, mChannel).execute();
        }
    };

    private final String TAG = "JCrashInstallationLocal";




    /**
     * 初始化
     * @param context  需要传ApplicationContext对象
     * @param taskId
     * @param appId
     * @param taskVersion
     * @param channel
     */
    public void install(Context context, int taskId, int appId, String taskVersion, String channel){
        mContext = context;
        mTaskId = taskId;
        mAppId = appId;
        mTaskVersion = taskVersion;
        mChannel = channel;

        //初始化数据库
        initDB(context);

        //初始化java异常捕获
        oldUncaughtExceptionHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                reportJavaException(e);
                //若有其它的第三方处理则抛出（如OneSDK）
                if(oldUncaughtExceptionHandler != null){
                    oldUncaughtExceptionHandler.uncaughtException(t, e);
                }
            }
        });

        //初始化natvie捕获机制
        mJCrash = JCrash.INSTANCE;
        try {
            mJCrash.install(mContext);
        } catch (IOException e) {
            e.printStackTrace();
        } catch (SQLException e) {
            e.printStackTrace();
        }

        //初始化ANR
        initAnr(context, taskId, appId, taskVersion, channel);

        //启动线程上传数据
        new UploadCrashEventTask(context).execute();
    }

    /**
     * 初始化数据库
     */
    private void initDB(Context context) {
        if(context != null){
            DBManager.getInstance(context).registerDB();
            String deviceId = DeviceUtils.getInstance(context).getDeviceId();
            String deviceType = DeviceUtils.getDeviceType();
            String deviceModel = DeviceUtils.getDeviceModel();
            String deviceSys = DeviceUtils.getDeviceSys();
            String mac = DeviceUtils.getMac();

            DeviceInfo deviceInfo = new DeviceInfo(deviceId, deviceType, deviceModel, deviceSys, mac);
            new SaveDeviceInfoTask(context, deviceInfo).execute();
        }
    }

    /**
     * 上报java异常到服务器
     * @param throwable The exception.
     */
    public void reportJavaException(Throwable throwable) {
        if(mIDealWithCrash != null){   //有自定义处理异常
            mIDealWithCrash.dealWithJavaCrash(throwable, getExceptionTrace(throwable));
        }else{
            LogUtils.e(TAG, "reportJavaException------mIDealWithCrash is null!!!");
        }
    }


    /**
     * 输出异常的详细日志
     * @param throwable
     * @return
     */
    public static String getExceptionTrace(Throwable throwable) {
        if (throwable != null) {
            StringWriter stringWriter = new StringWriter();
            PrintWriter printWriter = new PrintWriter(stringWriter);
            throwable.printStackTrace(printWriter);
            return stringWriter.toString();
        }else{
            return "No Exception";
        }
    }


    /**
     * 初始化监听ANR
     */
    private void initAnr(final Context context, final int taskId, final int appId, final String taskVersion, final String channel){
        AnrManager.Builder builder = new AnrManager.Builder(context)
                //默认监测模式为AnrManager.MonitorMode.LOOPER，这样指定AnrManager.MonitorMode.FRAME
                .monitorMode(AnrManager.MonitorMode.FRAME)
                .loggingEnabled(true)   //是否打印log
                .collectInterval(1000)  //监测采集堆栈时间间隔
                .thresholdTime(2000)    //触发卡顿时间阈值
                .callback(new AnrManager.AnrCallback() { //设置触发卡顿时回调
                    @Override
                    public void onBlockOccurs(String[] stackTraces, String anr, long... blockArgs) {
                        //stacktrace去重处理
                        if(stackTraces != null && stackTraces.length > 0){
                            Log.d(TAG, "onBlockOccurs stackTraces.length --------- " + stackTraces.length);
                            Set<String> set = new HashSet<String>();
                            for(String temp : stackTraces){
                                set.add(temp);
                            }
                            Iterator<String> iterator = set.iterator();
                            Log.d(TAG, "onBlockOccurs set.size --------- " + set.size());
                            while(iterator.hasNext()){
                                Log.e(TAG,"stackTraces------------\n" + iterator.next());
                            }
                        }

                        Log.e(TAG, "anr------------" + anr);
                        //Log.e(TAG, "blockArgs------------" + blockArgs);

                        //保存ANR异常信息到数据库，等待下次上传
                        String summary = getAnrSummary(context, stackTraces);
                        String detail = getAnrThreadStack(stackTraces);

                        CrashEvent crashEvent = new CrashEvent(summary, detail);
                        crashEvent.setLogType(ANR);
                        //未能正常执行异步任务
                        new SaveCrashEventTask(context, crashEvent, taskId, appId, taskVersion, channel).execute();
                    }
                });
        AnrManager.initialize(builder);
    }


    /**
     * 获取主线程的anr异常信息，只拿第一次出现的
     * @param stackTraces
     * @return
     */
    private String getAnrSummary(Context context, String[] stackTraces){
        if(stackTraces == null || stackTraces.length == 0){
            return "";
        }else{
            for(String stackTrace : stackTraces){
                if(!TextUtils.isEmpty(stackTrace)){
                    String[] splits = stackTrace.split(THREAD_TAG);
                    if(splits != null && splits.length > 0){
                        for(String split : splits){
                            LogUtils.d(TAG, "split-------" + split);
                            if(split.startsWith(MAIN_TAG) && split.contains(AppUtils.getAppProcessName(context))){   //是主线程报错，且包含接入应用的包名
                                return split;
                            }
                        }
                    }
                }
            }
        }
        return "ANR SUMMARY";
    }


    /**
     * 获取发生anr时的堆栈的全部信息
     * @param stackTraces
     * @return
     */
    private String getAnrThreadStack(String[] stackTraces){
        StringBuilder stringBuilder = new StringBuilder();
        for(String temp : stackTraces){
            stringBuilder.append(temp);
        }
        return stringBuilder.toString();
    }


    /**
     * 设置自定义处理crash
     * @param iDealWithCrash
     */
    public void setIDealWithCrash(IDealWithCrash iDealWithCrash) throws IOException {
        mIDealWithCrash = iDealWithCrash;
    }


    /**
     * 取消CrashSDK的使用，因为默认是开启的。
     */
    public void cancelCrashSDK(){
        if(oldUncaughtExceptionHandler != null){
            Thread.setDefaultUncaughtExceptionHandler(oldUncaughtExceptionHandler);
        }
    }


    public int getTaskId() {
        return mTaskId;
    }

    public int getAppId() {
        return mAppId;
    }

    public String getTaskVersion() {
        return mTaskVersion;
    }

    public String getChannel() {
        return mChannel;
    }

}
