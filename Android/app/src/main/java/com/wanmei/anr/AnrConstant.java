package com.wanmei.anr;




/**
 * ANR操作的相关常量
 * 完美世界
 * @Author Jack
 * @Date 2018/1/17 10:25
 * @Copyright:wanmei.com Inc. All rights reserved.
 */
public class AnrConstant {

    /**
     * 区分每一个线程的标记
     */
    public final static String THREAD_TAG = "===------===";

    public final static String MAIN_TAG = "main";

    /**
     * 主线程的标记
     */
    public final static String THREAD_MAIN_TAG = THREAD_TAG + MAIN_TAG;

    /**
     * 收集日志的间隔时间，不能大于触发卡顿时间间隔。
     */
    public static final int COLLECT_SPACE_TIME = 5000;

    /**
     * 触发卡顿的默认时间间隔
     */
    public final static long DEFAULT_THRESHOLD_TIME = 5000;

}
