package com.fujiang.hongguo;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Process;
import android.util.Log;

/**
 * 只读配置 Provider（v2.8c 诊断版）。
 *
 * 本版只加诊断日志，不放宽任何校验：
 *   - 仍然只实现 query()；insert/update/delete 抛异常
 *   - 仍然校验 Binder UID → getPackagesForUid → 必须包含 com.phoenix.read
 *   - 非授权调用仍然返回 null
 *
 * 诊断日志用 android.util.Log（Provider 运行在模块 App 进程，不能用 XposedBridge）：
 *   PROVIDER_CALL / PROVIDER_AUTH_OK / PROVIDER_AUTH_DENY /
 *   PROVIDER_FILE / PROVIDER_PARSE / PROVIDER_CURSOR
 */
public class ConfigProvider extends ContentProvider {

    private static final String TAG = "HGCFG";
    public static final String AUTHORITY = "com.fujiang.hongguo.hgconfig";
    public static final String TARGET_PACKAGE = "com.phoenix.read";
    public static final String COL_JSON = "json";
    public static final Uri URI = Uri.parse("content://" + AUTHORITY + "/config");

    private static final String[] COLUMNS = {COL_JSON};

    @Override
    public boolean onCreate() {
        Log.w(TAG, "PROVIDER_CREATE authority=" + AUTHORITY);
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        int caller = Binder.getCallingUid();
        String pkgList = "null";
        try {
            PackageManager pm = getContext().getPackageManager();
            String[] pkgs = pm.getPackagesForUid(caller);
            if (pkgs != null) pkgList = String.join(",", pkgs);
        } catch (Throwable t) {
            pkgList = "lookup_error:" + t.getClass().getSimpleName();
        }
        Log.w(TAG, "PROVIDER_CALL callerUid=" + caller + " pkgs=" + pkgList);

        if (!isAuthorized(caller, pkgList)) {
            Log.w(TAG, "PROVIDER_AUTH_DENY callerUid=" + caller + " pkgs=" + pkgList);
            return null;   // 未授权：保持原行为，返回 null（不放宽）
        }
        Log.w(TAG, "PROVIDER_AUTH_OK callerUid=" + caller + " pkgs=" + pkgList);

        String json;
        try {
            boolean exists = ConfigStore.file(getContext()).exists();
            long len = exists ? ConfigStore.file(getContext()).length() : -1;
            Log.w(TAG, "PROVIDER_FILE exists=" + exists + " length=" + len);
            json = ConfigStore.readRaw(getContext());
        } catch (Throwable t) {
            Log.w(TAG, "PROVIDER_FILE ERROR " + t.getClass().getSimpleName());
            json = null;
        }

        if (json == null) {
            Log.w(TAG, "PROVIDER_CURSOR result=EMPTY(reason=no_file) callerUid=" + caller);
            return new MatrixCursor(COLUMNS);   // 空游标：调用方按 fail-closed 处理
        }

        // 只校验 JSON 是否可解析，不打印内容
        try {
            ConfigStore.parse(json);
            Log.w(TAG, "PROVIDER_PARSE ok length=" + json.length());
        } catch (Throwable t) {
            Log.w(TAG, "PROVIDER_PARSE FAIL " + t.getClass().getSimpleName());
        }

        try {
            MatrixCursor c = new MatrixCursor(COLUMNS);
            c.addRow(new Object[]{json});
            Log.w(TAG, "PROVIDER_CURSOR result=OK length=" + json.length() + " callerUid=" + caller);
            return c;
        } catch (Throwable t) {
            Log.w(TAG, "PROVIDER_CURSOR result=EXCEPTION " + t.getClass().getSimpleName());
            return null;
        }
    }

    /** UID → 包名 → 白名单比对（与 v2.8b 完全一致，未放宽） */
    private boolean isAuthorized(int callerUid, String pkgList) {
        try {
            if (callerUid == Process.myUid()) {
                return false;
            }
            if (pkgList == null || "null".equals(pkgList)) {
                return false;
            }
            for (String p : pkgList.split(",")) {
                if (TARGET_PACKAGE.equals(p)) return true;
            }
            return false;
        } catch (Throwable t) {
            Log.w(TAG, "PROVIDER_AUTH_EXCEPTION " + t.getClass().getSimpleName());
            return false;
        }
    }

    /* ---------------- 只读：其它操作一律拒绝 ---------------- */

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("read-only provider");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("read-only provider");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("read-only provider");
    }
}
