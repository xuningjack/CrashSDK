package jack.com.demo;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;


import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Iterator;
import java.util.Map;
import java.util.Properties;


/**
 * 当程序发生Uncaught异常的时候,有该类来接管程序,并记录并发送错误报告.
 */
public final class CrashUtils implements Thread.UncaughtExceptionHandler {

    private static final String TAG = "CrashUtil";
    private static final boolean DEBUG = false;
    private static CrashUtils sINSTANCE;
    private Context mContext;

    /**
     * 使用Properties来保存设备的信息和错误堆栈信息
     */
    private Properties mDeviceCrashInfo = new Properties();
    private static final String VERSION_NAME = "VERSION_NAME";
    private static final String VERSION_CODE = "VERSION_CODE";
    private static final String STACK_TRACE = "STACK_TRACE";
    private static final String CURRENT_TIME = "CURRENT_TIME";
    /**
     * 错误报告文件的扩展名
     */
    private static final String CRASH_REPORTER_EXTENSION = ".crash";


    private CrashUtils() {
    }

    public synchronized static CrashUtils getInstance() {
        if (sINSTANCE == null) {
            sINSTANCE = new CrashUtils();
        }
        return sINSTANCE;
    }

    public void init(Context context) {
        mContext = context;
        Thread.setDefaultUncaughtExceptionHandler(this);
        Log.d(TAG, "init third crash success!!!");
    }

    @Override
    public void uncaughtException(final Thread thread, final Throwable throwable) {
        if (!handleException(throwable)) {
            Log.d(TAG, "init third crash sdk work !!! ");
        }
    }

    /**
     * 自定义错误处理,收集错误信息.
     * 发送错误报告等操作均在此完成.
     * 开发者可以根据自己的情况来自定义异常处理逻辑.
     *
     * @param throwable
     * @return true:如果处理了该异常信息.false:否则返回.
     */
    private boolean handleException(Throwable throwable) {
        if (throwable == null) {
            return true;
        }
        new Thread() {
            @Override
            public void run() {
                Looper.prepare();
                Looper.loop();
            }
        }.start();
        Log.e(TAG, "CrashSDK " + getExceptionTrace(throwable));
        //收集设备信息
        collectCrashDeviceInfo(mContext, throwable);
        //保存错误报告文件
        saveCrashInfoToFile();
        return true;
    }

    public static String getExceptionTrace(Throwable throwable) {
        if (throwable != null) {
            StringWriter stringWriter = new StringWriter();
            PrintWriter printWriter = new PrintWriter(stringWriter);
            throwable.printStackTrace(printWriter);
            return stringWriter.toString();
        }
        return "No Exception";
    }

    public void collectCrashDeviceInfo(Context context, Throwable throwable) {
        String date = new SimpleDateFormat("yyyy-MM-dd HH-mm-ss").format(new Date());
        mDeviceCrashInfo.put(CURRENT_TIME, date);
        try {
            PackageManager packageManager = context.getPackageManager();
            if (packageManager != null) {
                PackageInfo packageInfo = packageManager.getPackageInfo(context.getPackageName(),
                        PackageManager.GET_ACTIVITIES);
                if (packageInfo != null) {
                    mDeviceCrashInfo.put(VERSION_NAME,
                            packageInfo.versionName == null ? "No VersionName" : packageInfo.versionName);
                    mDeviceCrashInfo.put(VERSION_CODE, packageInfo.versionCode);
                }
            }
        } catch (PackageManager.NameNotFoundException e) {
            Log.e(TAG, "DfgaSDK Error while collect crash info", e);
        }
        mDeviceCrashInfo.put("VERSION.RELEASE", Build.VERSION.RELEASE);
        mDeviceCrashInfo.put("SDK", Build.VERSION.SDK_INT);

        Writer stringWriter = new StringWriter();
        PrintWriter printWriter = new PrintWriter(stringWriter);
        throwable.printStackTrace(printWriter);

        Throwable cause = throwable.getCause();
        while (cause != null) {
            cause.printStackTrace(printWriter);
            cause = cause.getCause();
        }
        String stacktrace = stringWriter.toString();
        printWriter.close();
        mDeviceCrashInfo.put(STACK_TRACE, stacktrace);
    }

    /**
     * 保存错误信息到文件中
     *
     * @return
     */
    private String saveCrashInfoToFile() {
        StringBuilder stringBuilder = new StringBuilder();
        Iterator iterator = mDeviceCrashInfo.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry entry = (Map.Entry) iterator.next();
            stringBuilder.append(entry.getKey())
                    .append("=")
                    .append(entry.getValue())
                    .append("\n");
        }

        try {
            File sdCardDir = Environment.getExternalStorageDirectory();
            StringBuilder filePath = new StringBuilder();
            filePath.append(sdCardDir).append("/").append(mContext.getPackageName()).append("/").
                    append(new SimpleDateFormat("yyyy-MM-dd HH-mm-ss").
                    format(new Date())).append(CRASH_REPORTER_EXTENSION);
            String path = filePath.toString();
            Log.d(TAG, "final path ------- " + path);
            File file = new File(path);
            if (!file.getParentFile().exists()) {
                file.getParentFile().mkdirs();
            }
            FileOutputStream outStream = new FileOutputStream(file);
            outStream.write(stringBuilder.toString().getBytes());
            outStream.close();

            return file.getPath();
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }
}
