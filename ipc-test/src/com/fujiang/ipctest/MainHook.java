package com.fujiang.ipctest;

import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.os.SystemClock;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 最小验证：在【红果进程的真实身份】下，尝试用显式 Component 绑定本测试包的 Service。
 *
 * 只做三件事：
 *   1. 记录 getPackageInfo(com.fujiang.ipctest) 是否可见（包可见性最直观检验）
 *   2. 显式 bindService，记录返回值 / 异常类型 / 耗时
 *   3. 若连上，发 MSG_PING 并记录回包字符串
 *
 * 不读取会员状态、不修改红果数据、不涉及权益逻辑。
 */
public class MainHook implements IXposedHookLoadPackage {

    private static final String TAG = "IPCTEST";
    private static final String HOST_PKG = "com.fujiang.ipctest";
    private static final String HOST_SVC = "com.fujiang.ipctest.PingService";
    private static final String TARGET = "com.phoenix.read";

    private static boolean started = false;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (lp == null || !TARGET.equals(lp.packageName)) return;
        try {
            XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (started) return;
                    started = true;
                    Context ctx = (Context) p.args[0];
                    runTest(ctx, lp.processName);
                }
            });
            XposedBridge.log(TAG + " hook attached, waiting Application#attach pid=" + android.os.Process.myPid());
        } catch (Throwable t) {
            XposedBridge.log(TAG + " hook FAIL " + t);
        }
    }

    private void runTest(Context ctx, String proc) {
        XposedBridge.log(TAG + " ==== TEST START process=" + proc
                + " callerUid=" + android.os.Process.myUid()
                + " callerPkg(by uid)=" + safePkgByUid(ctx) + " ====");

        // 1) 可见性直查
        long t0 = SystemClock.elapsedRealtime();
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(HOST_PKG, 0);
            XposedBridge.log(TAG + " VISIBILITY: VISIBLE pkg=" + pi.packageName
                    + " elapsed=" + (SystemClock.elapsedRealtime() - t0) + "ms");
        } catch (Throwable t) {
            XposedBridge.log(TAG + " VISIBILITY: NOT_VISIBLE_OR_ERROR " + t.getClass().getName()
                    + " : " + t.getMessage()
                    + " elapsed=" + (SystemClock.elapsedRealtime() - t0) + "ms");
        }

        // 2) 显式 bindService
        final Intent intent = new Intent();
        intent.setComponent(new ComponentName(HOST_PKG, HOST_SVC));
        final ServiceConnection conn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder binder) {
                XposedBridge.log(TAG + " BIND_CALLBACK onServiceConnected name=" + name);
                try {
                    Messenger m = new Messenger(binder);
                    Message msg = Message.obtain(null, PingService.MSG_PING);
                    msg.replyTo = new Messenger(new android.os.Handler(android.os.Looper.getMainLooper(), r -> {
                        Bundle b = r.getData();
                        XposedBridge.log(TAG + " IPC_REPLY = " + (b == null ? "null" : b.getString("reply")));
                        return true;
                    }));
                    m.send(msg);
                    XposedBridge.log(TAG + " IPC_SEND_OK");
                } catch (Throwable t) {
                    XposedBridge.log(TAG + " IPC_SEND_FAIL " + t.getClass().getName() + " : " + t.getMessage());
                }
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                XposedBridge.log(TAG + " BIND_CALLBACK onServiceDisconnected name=" + name);
            }

            @Override
            public void onNullBinding(ComponentName name) {
                XposedBridge.log(TAG + " BIND_CALLBACK onNullBinding name=" + name + "（组件存在但 onBind 返回 null）");
            }
        };

        long t1 = SystemClock.elapsedRealtime();
        try {
            boolean ok = ctx.bindService(intent, conn, Context.BIND_AUTO_CREATE);
            XposedBridge.log(TAG + " BIND_RESULT returned=" + ok
                    + " elapsed=" + (SystemClock.elapsedRealtime() - t1) + "ms");
        } catch (Throwable t) {
            XposedBridge.log(TAG + " BIND_EXCEPTION " + t.getClass().getName()
                    + " : " + t.getMessage()
                    + " elapsed=" + (SystemClock.elapsedRealtime() - t1) + "ms");
        }

        XposedBridge.log(TAG + " ==== TEST END（结果见上方 BIND_/VISIBILITY/IPC_ 行） ====");
    }

    private String safePkgByUid(Context ctx) {
        try {
            String[] ps = ctx.getPackageManager().getPackagesForUid(android.os.Process.myUid());
            return ps == null ? "null" : String.join(",", ps);
        } catch (Throwable t) {
            return "err:" + t.getClass().getSimpleName();
        }
    }
}
