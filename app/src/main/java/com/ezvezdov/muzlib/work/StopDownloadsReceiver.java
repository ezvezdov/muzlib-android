package com.ezvezdov.muzlib.work;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.ezvezdov.muzlib.MuzlibApplication;

/** "Stop" in the download notification: stops the whole queue, like Stop all in the app. */
public class StopDownloadsReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        ((MuzlibApplication) context.getApplicationContext()).downloadQueue().stopAll();
    }
}
