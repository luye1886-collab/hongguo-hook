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
 * 只读配置 Provider（阶段B 跨进程通道）。
 *
 * 权限模型（不使用 signature 权限——双方不同签名，signature 权限目标 App 拿不到）：
 *   1. 校验 Binder 调用 UID（Binder.getCallingUid()）
 *   2. 用 PackageManager.getPackagesForUid(uid) 取该 UID 对应的包名列表
 *      —— 多用户场景下不同用户会得到不同 UID，但都能映射回包名，因此按包名判断可跨用户成立
 *   3. 仅当包名列表中包含 com.phoenix.read 时才允许读取
 *   4. 只实现 query()；insert/update/delete 一律抛 UnsupportedOperationException
 *   5. 非授权调用返回 null（不抛异常，避免给调用方可利用的错误信息）
 *
 * 数据来源：模块 App 私有目录里的 hg_cfg.json（由 ConfigStore 原子写入）。
 * 对外只暴露 "json" 一列，不暴露文件路径等内部信息。
 */
public class ConfigProvider extends ContentProvider {

    private static final String TAG = "HGCFG";
    public static final String AUTHORITY = "com.fujiang.hongguo.hgconfig";
    public static final String TARGET_PACKAGE = "com.phoenix.read";
    public static final String COL_JSON = "json";
    public static final Uri URI =
            Uri.parse("content://" + AUTHORITY + "/config");

    private static final String[] COLUMNS = {COL_JSON};

    @Override
    public boolean onCreate() {
        Log.i(TAG, "ConfigProvider.onCreate authority=" + AUTHORITY);
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        int caller = Binder.getCallingUid();
        if (!isAuthorized(caller)) {
            Log.w(TAG, "拒绝未授权查询 callerUid=" + caller);
            return null;
        }

        String json = ConfigStore.readRaw(getContext());
        if (json == null) {
            // 没有配置 = 让调用方 fail-closed；这里返回空游标而不是伪造默认值
            Log.w(TAG, "配置不存在，返回空结果 callerUid=" + caller);
            return new MatrixCursor(COLUMNS);
        }

        MatrixCursor c = new MatrixCursor(COLUMNS);
        c.addRow(new Object[]{json});
        Log.i(TAG, "配置已下发 callerUid=" + caller + " 长度=" + json.length());
        return c;
    }

    /** UID → 包名 → 白名单比对（跨用户安全） */
    private boolean isAuthorized(int callerUid) {
        try {
            if (callerUid == Process.myUid()) {
                // 模块 App 自己直接读文件，不需要走 Provider
                return false;
            }
            PackageManager pm = getContext().getPackageManager();
            String[] pkgs = pm.getPackagesForUid(callerUid);
            if (pkgs == null) {
                Log.w(TAG, "UID 无对应包名 callerUid=" + callerUid);
                return false;
            }
            for (String p : pkgs) {
                if (TARGET_PACKAGE.equals(p)) return true;
            }
            Log.w(TAG, "包名不在白名单 callerUid=" + callerUid + " pkgs=" + String.join(",", pkgs));
            return false;
        } catch (Throwable t) {
            Log.e(TAG, "授权校验异常，按拒绝处理: " + t);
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
