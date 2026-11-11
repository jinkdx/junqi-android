package com.pure.junqi;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** 崩溃信息展示页：把异常堆栈直接显示出来，便于定位问题 */
public class CrashActivity extends Activity {

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF1C1B1A);
        root.setPadding(dp(16), dp(24), dp(16), dp(16));
        setContentView(root);

        TextView title = new TextView(this);
        title.setText("程序出错了");
        title.setTextSize(20);
        title.setTextColor(0xFFE53935);
        title.setTypeface(Typeface.create("serif", Typeface.BOLD));
        root.addView(title);

        TextView tip = new TextView(this);
        tip.setText("请把下面的错误信息截图发给我，我据此修复。");
        tip.setTextSize(12);
        tip.setTextColor(0xFF9A8D77);
        tip.setPadding(0, dp(6), 0, dp(12));
        root.addView(tip);

        ScrollView sv = new ScrollView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(sv, lp);

        TextView body = new TextView(this);
        body.setText("【错误堆栈】\n" + Crash.lastTrace()
                + "\n\n【运行日志】\n" + Crash.logcat()
                + "\n\n【最后步骤】\n" + Crash.breadcrumb());
        body.setTextSize(11);
        body.setTextColor(0xFFEDE0C8);
        body.setTypeface(Typeface.MONOSPACE);
        body.setPadding(dp(10), dp(10), dp(10), dp(10));
        body.setBackgroundColor(0xFF2A2927);
        sv.addView(body);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(12), 0, 0);
        row.setGravity(Gravity.CENTER);
        root.addView(row);

        Button copy = new Button(this);
        copy.setText("复制错误信息");
        copy.setAllCaps(false);
        copy.setTextSize(14);
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("crash",
                        "【错误堆栈】\n" + Crash.lastTrace()
                                + "\n\n【运行日志】\n" + Crash.logcat()
                                + "\n\n【最后步骤】\n" + Crash.breadcrumb()));
                Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
            }
        });
        row.addView(copy, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button clear = new Button(this);
        clear.setText("清空记录");
        clear.setAllCaps(false);
        clear.setTextSize(14);
        clear.setOnClickListener(v -> {
            Crash.clear();
            Toast.makeText(this, "已清空", Toast.LENGTH_SHORT).show();
            finish();
        });
        row.addView(clear, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button restart = new Button(this);
        restart.setText("重新启动");
        restart.setAllCaps(false);
        restart.setTextSize(14);
        restart.setOnClickListener(v -> {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(i);
            finish();
        });
        row.addView(restart, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }
}
