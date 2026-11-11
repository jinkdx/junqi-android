package com.pure.junqi;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * 崩溃信息记录：把堆栈持久化到 SharedPreferences，
 * 即使进程被杀掉，下次打开也能读到上一次的错误。
 */
public final class Crash {

    private static final String TAG = "XQ";
    private static final String PREF = "crash_log";
    private static final String KEY = "last";
    private static final String KEY_BREAD = "breadcrumb";

    private static volatile Context ctx;

    public static void init(Context c) {
        ctx = c.getApplicationContext();
    }

    /** 关键步骤留痕，用于定位崩溃发生在哪一步 */
    public static void step(String msg) {
        Log.d(TAG, "STEP " + msg);
        try {
            if (ctx != null) {
                SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
                String old = sp.getString(KEY_BREAD, "");
                old = old + "\n" + msg;
                if (old.length() > 2000) old = old.substring(old.length() - 2000);
                sp.edit().putString(KEY_BREAD, old).commit();
            }
        } catch (Throwable ignored) {
        }
    }

    public static void record(String where, Throwable t) {
        String trace = stringify(where, t);
        Log.e(TAG, trace);
        save(KEY, trace);
    }

    static String stringify(String where, Throwable t) {
        try {
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            pw.println("出错位置: " + where);
            pw.println("设备: " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                    + " / Android " + android.os.Build.VERSION.RELEASE + " (API "
                    + android.os.Build.VERSION.SDK_INT + ")");
            pw.println("进程: " + android.os.Process.myPid());
            if (t != null) t.printStackTrace(pw);
            pw.flush();
            return sw.toString();
        } catch (Throwable e) {
            return where + " : " + t;
        }
    }

    private static void save(String key, String value) {
        try {
            if (ctx != null) {
                ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                        .putString(key, value).commit();
            }
        } catch (Throwable ignored) {
        }
    }

    public static String lastTrace() {
        try {
            if (ctx == null) return "(尚未初始化)";
            return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                    .getString(KEY, "(无错误信息)");
        } catch (Throwable e) {
            return "(读取失败: " + e + ")";
        }
    }

    public static String breadcrumb() {
        try {
            if (ctx == null) return "";
            return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                    .getString(KEY_BREAD, "(无步骤记录)");
        } catch (Throwable e) {
            return "(读取失败)";
        }
    }

    public static void clear() {
        try {
            if (ctx != null) {
                ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                        .putString(KEY, "(无错误信息)")
                        .putString(KEY_BREAD, "")
                        .commit();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 异常的简短摘要（类名 + 信息 + 前 4 行堆栈） */
    public static String brief(Throwable t) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append(t == null ? "null" : t.getClass().getName());
            if (t != null && t.getMessage() != null) sb.append(": ").append(t.getMessage());
            StackTraceElement[] st = t == null ? null : t.getStackTrace();
            if (st != null) {
                for (int i = 0; i < Math.min(4, st.length); i++) {
                    sb.append("\n  ").append(st[i].toString());
                }
            }
            return sb.toString();
        } catch (Throwable e) {
            return String.valueOf(t);
        }
    }

    /** 读取本进程的 logcat，只保留“本次运行”的崩溃，过滤历史残留 */
    public static String logcat() {
        StringBuilder sb = new StringBuilder();
        int myPid = android.os.Process.myPid();
        String pidTag = "(" + myPid + ")";
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"logcat", "-d", "-v", "brief"});
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            int n = 0;
            while ((line = br.readLine()) != null && n < 4000) {
                boolean mine = line.contains(pidTag);
                boolean isCrash = line.contains("AndroidRuntime") || line.contains("FATAL");
                if (mine && (isCrash || line.contains(TAG))) {
                    sb.append(line).append("\n");
                    n++;
                }
            }
            br.close();
        } catch (Throwable e) {
            sb.append("(读取日志失败: ").append(e).append(")");
        }
        if (sb.length() == 0) {
            sb.append("本次运行无崩溃记录（已自动过滤旧版本残留日志）。\n");
            sb.append("若仍有问题，请在复现后立刻打开本页。");
        }
        return sb.toString();
    }
}
