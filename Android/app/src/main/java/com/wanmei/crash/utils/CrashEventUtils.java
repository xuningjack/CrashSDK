package com.wanmei.crash.utils;

import android.content.Context;

import org.stenerud.kscrash.BuildConfig;
import com.wanmei.crash.bean.CrashEvent;




/**
 * Crash日志操作的工具类
 * 完美世界
 * @Author Jack
 * @Date 2018/1/3 17:09
 * @Copyright:wanmei.com Inc. All rights reserved.
 */
public class CrashEventUtils {

    /**
     * crash sdk的version信息
     */
    private static final String CRASH_VERSION = BuildConfig.VERSION_NAME;


    /**
     * 封装Crash异常事件，增加公共的属性
     * @param crashEvent
     * @return
     */
    public static CrashEvent encapsulateCrashEvent(Context context, CrashEvent crashEvent, String taskId,
                                            String appId, String taskVersion, String channel){
        if(crashEvent == null){
            crashEvent = new CrashEvent();
        }
        crashEvent.setSdkVersion(CRASH_VERSION);
        String appVersion = AppUtils.getAppVersionName(context);
        crashEvent.setAppVersion(appVersion);
        crashEvent.setTaskId(taskId);
        crashEvent.setAppId(appId);
        crashEvent.setTaskVersion(taskVersion);
        crashEvent.setChannel(channel);
        crashEvent.setTimestamp(String.valueOf(System.currentTimeMillis()));
        return crashEvent;
    }


}
