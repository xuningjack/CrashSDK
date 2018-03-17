package com.wanmei.crash.bean;


import com.pwrd.google.gson.annotations.Expose;
import com.pwrd.google.gson.annotations.SerializedName;


/**
 * 上传事件的结果
 * @author Jack
 */
public class UploadInfoResult {

    @Expose
    @SerializedName("Result")
    protected int result;
    @Expose
    @SerializedName("msg")
    protected String message;


    public int getResult() {
        return result;
    }

    public void setResult(int result) {
        this.result = result;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    @Override
    public String toString() {
        return "UploadInfoResult{" +
                "result=" + result +
                ", message='" + message + '\'' +
                '}';
    }
}
