package com.wanmei.crash.net;

import android.content.Context;

import com.wanmei.crash.common.Constant;
import com.wanmei.crash.utils.GzipUtils;
import com.wanmei.crash.utils.IOUtils;
import com.wanmei.crash.utils.LogUtils;
import com.wanmei.crash.utils.SHA1Utils;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.net.UnknownHostException;




/**
 * 网络连接工具类
 * @author Jack
 */
public class HttpConnection {

    private String mCurrentTime;

    public static final String CHARSET_UTF8 = "UTF-8";
    private static final String TAG = "AndroidHttpConnection";




    /**
     * 发送crash日志的请求
     *
     * @param context
     * @param httpRequest
     * @param isGzip
     * @param proxy
     * @param isRetry     当发生域名解析异常后是否重试
     * @return
     */
    public String getUploadContent(Context context, HttpRequest httpRequest,
                                   boolean isGzip, Proxy proxy, boolean isRetry) {
        HttpURLConnection urlConnection = null;
        URL url = null;
        try {
            String params = httpRequest.getParams();
            urlConnection = postConnection(httpRequest, params, isGzip, proxy);
            url = urlConnection.getURL();
            LogUtils.d(TAG, "\n\n-- url:" + urlConnection.getRequestMethod() + "\n" + url);
            LogUtils.d(TAG, "\n\n-- url param:" + params);

            //得到请求的输出流对象
            OutputStream out = urlConnection.getOutputStream(); //要把post请求的数据输入给请求
            if (isGzip && params != null) {   //使用gzip压缩
                byte[] paramsByte = GzipUtils.compressForGzip(params);
                if (paramsByte != null) {
                    out.write(paramsByte);
                }
            } else if (params != null) {   //不使用gzip压缩，把数据写入请求的Body
                out.write(params.getBytes());
            }
            out.flush();
            out.close();

            InputStream inputStream = urlConnection.getInputStream();
            String string = IOUtils.toString(inputStream, CHARSET_UTF8);
            LogUtils.d(TAG, "server back---------" + string);
            if (urlConnection.getResponseCode() == 200) {
                LogUtils.d(TAG, "succeed server give:\n" + urlConnection.getResponseMessage());
                return string;
            } else {
                LogUtils.d(TAG, "getUploadContent error code " + String.valueOf(urlConnection.getResponseCode()));
            }
        } catch (UnknownHostException e) {   //dns解析错误
            LogUtils.e(TAG, "getUploadContent------------ UnknownHostException");
            if (isRetry) {
                if (url != null) {  // 域名解析失败，且需要重传
                    String host = urlConnection.getURL().getHost();
                    LogUtils.d(TAG, "host------------" + host);
                    Proxy proxyTemp = null;
                    getUploadContent(context, httpRequest, isGzip, proxyTemp, false);
                }
            }
        } catch (Exception e) {
            LogUtils.e(TAG, "error when getUploadContent: " + e.getCause() + "----" + e.getMessage());
            return null;
        }
        return null;
    }

    /**
     * 配置POST请求网络参数
     *
     * @param request
     * @param isGzip  是否使用gzip压缩流
     * @return
     * @throws IOException
     */
    public HttpURLConnection postConnection(HttpRequest request, String params,
                                            boolean isGzip, Proxy proxy) throws IOException {
        URL url = new URL(request.getUrl());
        HttpURLConnection conn;
        if (proxy == null) {
            conn = (HttpURLConnection) url.openConnection();
        } else {
            conn = (HttpURLConnection) url.openConnection(proxy);
        }
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", HttpRequest.DEFAULT_URLENCODE);
        if (isGzip) {
            conn.setRequestProperty("Content-Encoding", HttpRequest.DEFAULT_CONTENT_ENCODING);
        }
        mCurrentTime = String.valueOf(System.currentTimeMillis());
        conn.setRequestProperty("ts", mCurrentTime);
        conn.setConnectTimeout(request.getConnectTimeOut());
        conn.setRequestProperty("key", addKeyHeader(params, isGzip));   //设置key
        conn.setRequestMethod("POST");
        return conn;
    }

    /**
     * 增加key的头部
     *
     * @param params
     * @return
     */
    public String addKeyHeader(String params, boolean isGzip) {
        int length = 0;
        if (params != null) {
            if (!isGzip) {
                length = params.getBytes().length;
            } else {
                length = GzipUtils.getCompressForGzip(params);
            }
        }
        LogUtils.d(TAG, "after gzip length:" + length);
        LogUtils.d(TAG, "currentTime+private key+length:" + mCurrentTime + Constant.PRIVATE_KEY + length);
        String key = SHA1Utils.SHA1(mCurrentTime + Constant.PRIVATE_KEY + length);
        LogUtils.d(TAG, "key:" + key);
        return key;
    }
}
