package com.wanmei.crash.utils;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import static android.content.Context.MODE_PRIVATE;
import static com.wanmei.crash.common.Constant.CrashUrl.CDN_URL1;
import static com.wanmei.crash.common.Constant.CrashUrl.CDN_URL2;





/**
 * 共享参数操作类
 * 完美世界
 * @Author Jack
 * @Date 2017/11/23 16:33
 * @Copyright:wanmei.com Inc. All rights reserved.
 */
public class PreferenceUtils {


    private static SharedPreferences mSharePreference;
    private static SharedPreferences.Editor mEditor;
    private Context mContext;


    /**
     * 支持读写的全局sp控制
     */
    private final static int MODE = MODE_PRIVATE;


    /**
     * 共享参数文件的名称
     */
    private static final String TAG = "PreferenceUtils";
    /**
     * 上次上传的url
     */
    private static final String PREFERENCE_UPLOAD_URL = "preference_upload_url";


    /**
     * 要单例，防止读写问题
     *
     * @param context
     */
    private PreferenceUtils(Context context) {
        mContext = context;
        mSharePreference = mContext.getSharedPreferences(TAG, MODE);
        mEditor = mSharePreference.edit();
    }

    private static PreferenceUtils mPreferenceUtils;

    public static PreferenceUtils getInstance(Context context){
        if(mPreferenceUtils == null){
            mPreferenceUtils = new PreferenceUtils(context);
        }
        return mPreferenceUtils;
    }




    /**
     * 设置上传服务器的url，上次为cdn2这次就是1
     */
    public boolean updateUploadURL(){
        if(TextUtils.equals(getUploadURL(), CDN_URL2)){
            mEditor.putString(PREFERENCE_UPLOAD_URL, CDN_URL1);
        }else{
            mEditor.putString(PREFERENCE_UPLOAD_URL, CDN_URL2);
        }
        return mEditor.commit();
    }

    /**
     * 返回上传服务器的url
     * @return
     */
    public String getUploadURL(){
        return mSharePreference.getString(PREFERENCE_UPLOAD_URL, CDN_URL1);
    }


}
