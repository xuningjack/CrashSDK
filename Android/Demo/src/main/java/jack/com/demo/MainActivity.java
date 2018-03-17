package jack.com.demo;

import android.app.Activity;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import com.tencent.bugly.crashreport.CrashReport;
import com.wanmei.crash.init.JCrashInstallationLocal;

import org.json.JSONObject;
import org.stenerud.kscrash.JCrash;

import java.util.List;


public class MainActivity extends Activity implements View.OnClickListener {

    private final String TAG = "MainActivity";
    private Button mInitCrashSdkButton, mInitThirdCrashButton, mJavaIOExceptionButton,
            mAnrButton, mShowNativeButton;
    private TextView mTextView;


    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        mInitCrashSdkButton = (Button)findViewById(R.id.init_crash_sdk);
        mInitCrashSdkButton.setOnClickListener(this);
        mInitThirdCrashButton = (Button)findViewById(R.id.init_third_crash);
        mInitThirdCrashButton.setOnClickListener(this);
        mJavaIOExceptionButton = (Button) findViewById(R.id.java_arithmetic_exception);
        mJavaIOExceptionButton.setOnClickListener(this);
        mShowNativeButton = (Button)findViewById(R.id.button_show_native);
        mShowNativeButton.setOnClickListener(this);
        mAnrButton = (Button)findViewById(R.id.button_anr);
        mAnrButton.setOnClickListener(this);

        final Button javaNullPointerExceptionButton = (Button) findViewById(R.id.java_nullpointer_exception);
        javaNullPointerExceptionButton.setOnClickListener(this);

        final Button nativeButton = (Button) findViewById(R.id.button_native);
        nativeButton.setOnClickListener(this);

        final Button cppButton = (Button) findViewById(R.id.button_cpp);
        cppButton.setOnClickListener(this);

        mTextView = (TextView)findViewById(R.id.textView);
        mTextView.setOnLongClickListener(new View.OnLongClickListener(){
            @Override
            public boolean onLongClick(View view) {
                ClipboardManager cmb = (ClipboardManager) MainActivity.this.getSystemService(Context.CLIPBOARD_SERVICE);
                cmb.setText(mTextView.getText().toString().trim().replaceAll("\n", "")
                .replaceAll("\t", "")); //将内容放入粘贴管理器,在别的地方长按选择"粘贴"即可
                Toast.makeText(MainActivity.this, "复制完成", Toast.LENGTH_LONG).show();
                return false;
            }
        });

    }


    @Override
    public void onClick(View v) {
        switch (v.getId()) {
            case R.id.init_crash_sdk:   //本地处理crash
                Context context = MainActivity.this.getApplicationContext();
                int taskId = 1;
                int appId = 1000;
                String taskVersion = "1.0.0";
                String channel = "Lily";
                JCrashInstallationLocal.INSTANCE.install(context, taskId, appId, taskVersion, channel);
                break;
            case R.id.init_third_crash:   //bugly初始化
                //CrashUtils.INSTANCE.init(this);
                CrashReport.initCrashReport(getApplicationContext(), "9412623745", false);
                break;
            case R.id.java_arithmetic_exception:
                makeJavaArithmeticException();
                finishActivity();
                break;
            case R.id.java_nullpointer_exception:
                makeNullPointerException();
                finishActivity();
                break;
            case R.id.button_native:
                causeNativeCrash();
                finishActivity();
                break;
            case R.id.button_cpp:
                causeCPPException();
                finishActivity();
                break;
            case R.id.button_show_native:   //获取底层的crash日志
                List<JSONObject> reports = JCrash.INSTANCE.getAllNativeReports();
                Log.e(TAG, "native reports ---------- " + reports.toString().trim());
                mTextView.setText(reports.toString().trim());
                break;
            case R.id.button_anr:   //产生ANR异常
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    e.printStackTrace();
                }
                break;
            default:
                break;
        }
    }

    private void finishActivity(){
        if(MainActivity.this != null && !MainActivity.this.isFinishing()){
            MainActivity.this.finish();
            System.exit(0);
        }
    }

    /**
     * 构造数学异常
     */
    private void makeJavaArithmeticException() {
        int a = 1 / 0;
    }

    /**
     * 构造空指针异常
     */
    private void makeNullPointerException() {
        String temp = null;
        temp.contains("aaaa");
    }


    /**
     * A native method that is implemented by the 'native-lib' native library,
     * which is packaged with this application.
     */
    public native String stringFromTimestamp(long timestamp);

    private native void causeNativeCrash();

    private native void causeCPPException();


}
