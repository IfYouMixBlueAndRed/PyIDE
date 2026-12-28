package com.pyide.app;

import android.app.*;
import android.content.Intent;
import android.os.IBinder;

// Shows a notification while code or a terminal is running, so Android keeps the app
public class KeepAliveService extends Service {
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("run", "Running code", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0,
                getPackageManager().getLaunchIntentForPackage(getPackageName()), PendingIntent.FLAG_IMMUTABLE);
        startForeground(1, new Notification.Builder(this, "run")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("MPyIDE is running")
                .setContentText("Tap to return to your code or terminal")
                .setContentIntent(open)
                .build());
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
