package com.wanmei.crash.utils;

import android.text.TextUtils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;


/**
 * Gzip的工具类
 */
public class GzipUtils {

    /**
     * gzip压缩数据
     *
     * @param unGzipStr
     * @return
     */
    public static byte[] compressForGzip(String unGzipStr) {
        if (TextUtils.isEmpty(unGzipStr)) {
            return null;
        }
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            GZIPOutputStream gzip = new GZIPOutputStream(baos);
            gzip.write(unGzipStr.getBytes());
            gzip.flush();
            gzip.close();
            byte[] encode = baos.toByteArray();
            int i = encode.length;
            baos.flush();
            baos.close();
            return encode;
        } catch (UnsupportedEncodingException e) {
            e.printStackTrace();
        } catch (IOException e) {
            e.printStackTrace();
        }

        return null;
    }


    /**
     * 获取参数字符串的gzip长度
     *
     * @param unGzipStr
     * @return
     */
    public static int getCompressForGzip(String unGzipStr) {
        if (TextUtils.isEmpty(unGzipStr)) {
            return 0;
        }
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            GZIPOutputStream gzip = new GZIPOutputStream(baos);
            gzip.write(unGzipStr.getBytes());
            gzip.flush();
            gzip.close();
            byte[] encode = baos.toByteArray();
            int i = encode.length;
            baos.flush();
            baos.close();
            return i;
        } catch (UnsupportedEncodingException e) {
            e.printStackTrace();
        } catch (IOException e) {
            e.printStackTrace();
        }
        return 0;
    }


    /**
     * Gzip解压数据
     *
     * @param gzipStr
     * @return
     */
    public static byte[] decompressForGzip(String gzipStr) {
        if (TextUtils.isEmpty(gzipStr)) {
            return null;
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayInputStream in = new ByteArrayInputStream(gzipStr.getBytes("UTF-8"));
            GZIPInputStream gzip = new GZIPInputStream(in);
            byte[] buffer = new byte[256];
            int n = 0;
            while ((n = gzip.read(buffer, 0, buffer.length)) > 0) {
                out.write(buffer, 0, n);
            }
            gzip.close();
            in.close();
            out.close();
            return buffer;

        } catch (IOException e) {
            e.printStackTrace();
        }
        return null;
    }
}
