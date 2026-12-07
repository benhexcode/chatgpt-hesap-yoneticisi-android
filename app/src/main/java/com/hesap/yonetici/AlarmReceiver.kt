// Hexcode 1982
package com.hesap.yonetici

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("limit", "Limit sıfırlandı", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(c, "limit")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("ChatGPT hesabı boşta")
            .setContentText(i.getStringExtra("n") ?: "")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify((i.getStringExtra("i") ?: "").hashCode(), n)
    }
}
