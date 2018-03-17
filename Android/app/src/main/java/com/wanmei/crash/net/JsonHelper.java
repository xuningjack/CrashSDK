package com.wanmei.crash.net;


import com.pwrd.google.gson.Gson;
import com.pwrd.google.gson.GsonBuilder;
import com.pwrd.google.gson.reflect.TypeToken;

import org.json.JSONException;


/**
 * gson操作工具类
 * @author Jack
 */
public class JsonHelper {

    /**
     * 通过json字符串获取实体对象
     *
     * @param s
     * @param type
     * @param <T>
     * @return
     * @throws JSONException
     */
    public static <T> T getResultBean(String s, TypeToken<T> type) throws JSONException {
        Gson gson = new GsonBuilder().excludeFieldsWithoutExposeAnnotation().create();
        return (T) gson.fromJson(s, type.getType());
    }

}
