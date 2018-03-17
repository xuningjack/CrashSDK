package com.wanmei.crash.common;




/**
 * 公共常量
 * 完美世界
 * @Author Jack
 * @Date 2017/11/16 17:45
 * @Copyright:wanmei.com Inc. All rights reserved.
 */
public class Constant {


    /**
     * 生成token和上传key时使用的私钥，和DfgaSDK一样
     */
    public static String PRIVATE_KEY = "Ja2wE127f5L7dFM131A16aU0mdh9I6nq";

    /**
     * crash的类别
     */
    public final class CrashType{
        public final static String JAVA_CRASH = "1.1", NATVIE_CRASH = "1.2", ANR = "1.3";
    }


    /**
     * 系统类型  1：ios越狱，2：安卓，3：ios官方
     */
    public static final short OS_TYPE = 2;

    /**
     * 默认值
     */
    public static final class DefaultValue{
        /**
         * 无默认值
         */
        public static final String NO_DEFAULT = "";
        /**
         * NULL字符串
         */
        public static final String NULL = "NULL";
        /**
         * JsonArray或字符串数组的默认值
         */
        public static final String ARRAY_DEFAULT = "[]";
    }


    /**
     * 上传crash事件的服务器的url
     */
    public static final class CrashUrl {
        /**
         * cdn地址1
         */
        public static final String CDN_URL1 = "http://log1.wanmei.com/rc/crash";
        /**
         * cdn地址2
         */
        public static final String CDN_URL2 = "http://log2.wanmei.com/rc/crash";
    }



}
