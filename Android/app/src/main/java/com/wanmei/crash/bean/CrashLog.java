package com.wanmei.crash.bean;

import com.pwrd.google.gson.annotations.Expose;
import com.pwrd.google.gson.annotations.SerializedName;

import java.util.List;


/**
 * 上传的crash日志
 * 完美世界
 * @Author Jack
 * @Date 2017/11/20 19:33
 * @Copyright:wanmei.com Inc. All rights reserved.
 */
public class CrashLog {


    @Expose
    @SerializedName("device")
    protected DeviceInfo device;
    @Expose
    @SerializedName("exception")
    protected List<CrashEvent> exception;


    public CrashLog() {
        super();
    }

    public CrashLog(DeviceInfo device, List<CrashEvent> exception) {
        this.device = device;
        this.exception = exception;
    }

    public DeviceInfo getDevice() {
        return device;
    }

    public CrashLog setDevice(DeviceInfo device) {
        this.device = device;
        return this;
    }

    public List<CrashEvent> getException() {
        return exception;
    }

    public CrashLog setException(List<CrashEvent> exception) {
        this.exception = exception;
        return this;
    }


    @Override
    public String toString() {
        return "CrashLog{" +
                "device=" + device +
                ", exception=" + exception +
                '}';
    }
}
