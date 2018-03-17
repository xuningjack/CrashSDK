package com.wanmei.crash.net;



/**
 * Http请求类
 * @author Jack
 */
public class HttpRequest {

    public static final short METHOD_POST = 1;
    public static final String DEFAULT_ENCODE = "UTF-8";
    public static final int DEFAULT_CONNECT_TIMEOUT = 10000;   // 10 * 1000ms
    public static final String DEFAULT_URLENCODE = "application/x-www-form-urlencoded;charset=UTF-8;json";
    public static final String DEFAULT_CONTENT_ENCODING = "gzip";

    private String encode = DEFAULT_ENCODE;
    private int connectTimeOut = DEFAULT_CONNECT_TIMEOUT;
    private String urlEncode = DEFAULT_URLENCODE;
    private String url;
    private short method;
    private String paramStr;


    public HttpRequest(String url, short method, String paramStr) {
        this.url = url;
        this.method = method;
        this.paramStr = paramStr;
    }

    public HttpRequest(String url, short method) {
        this.url = url;
        this.method = method;
    }

    public String getEncode() {
        return encode;
    }

    public void setEncode(String encode) {
        this.encode = encode;
    }

    public int getConnectTimeOut() {
        return connectTimeOut;
    }

    public void setConnectTimeOut(int connectTimeOut) {
        this.connectTimeOut = connectTimeOut;
    }

    public String getUrlEncode() {
        return urlEncode;
    }

    public void setUrlEncode(String urlEncode) {
        this.urlEncode = urlEncode;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public short getMethod() {
        return method;
    }

    public void setMethod(short method) {
        this.method = method;
    }

    public String getParams() {
        return paramStr;
    }

    public void setParams(String params) {
        this.paramStr = paramStr;
    }

}
