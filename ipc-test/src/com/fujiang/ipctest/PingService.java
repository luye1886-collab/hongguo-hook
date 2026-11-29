package com.fujiang.ipctest;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

/** 最小被测服务：收到 MSG_PING 就回一个固定字符串（附带接收方 uid/包名，便于取证） */
public class PingService extends Service {

    public static final int MSG_PING = 1;
    private static final String TAG = "IPCTEST";

    private final Messenger messenger = new Messenger(new Handler(msg -> {
        if (msg.what != MSG_PING) return false;
        String reply = "PONG from ipctest uid=" + Process.myUid()
                + " pid=" + Process.myPid()
                + " ts=" + System.currentTimeMillis();
        Log.w(TAG, "SERVICE_GOT_PING reply=" + reply);
        if (msg.replyTo != null) {
            Message r = Message.obtain(null, MSG_PING);
            Bundle b = new Bundle();
            b.putString("reply", reply);
            r.setData(b);
            try {
                msg.replyTo.send(r);
                Log.w(TAG, "SERVICE_REPLY_OK");
            } catch (RemoteException e) {
                Log.w(TAG, "SERVICE_REPLY_FAIL " + e.getClass().getSimpleName());
            }
        }
        return true;
    }));

    @Override
    public IBinder onBind(Intent intent) {
        Log.w(TAG, "SERVICE_ON_BIND callerUid=" + android.os.Binder.getCallingUid()
                + " action=" + (intent == null ? "null" : intent.getAction()));
        return messenger.getBinder();
    }
}
