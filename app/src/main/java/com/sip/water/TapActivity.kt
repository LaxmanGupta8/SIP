package com.sip.water

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import java.util.Calendar

// Opens invisibly when a tag is tapped, logs the water, shows a notification, and closes.
class TapActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val ml = intent?.data?.lastPathSegment?.toIntOrNull() ?: 0
        if (ml in 1..24000) record(ml)
        finish()
    }

    private fun record(ml: Int) {
        val p = getSharedPreferences("sip", MODE_PRIVATE)
        val c = Calendar.getInstance()
        val day = "${c.get(Calendar.YEAR)}-${c.get(Calendar.MONTH) + 1}-${c.get(Calendar.DAY_OF_MONTH)}"
        val tot = if (p.getString("day", "") == day) p.getInt("tot", 0) else 0
        val add = minOf(ml, 24000 - tot)
        if (add > 0) {
            val old = p.getString("pending", "") ?: ""
            p.edit().putString("day", day).putInt("tot", tot + add)
                .putString("pending", (if (old.isEmpty()) "" else "$old,") + "${System.currentTimeMillis()}:$add").apply()
        }
        val text = if (add <= 0) "Daily limit reached (24 L)"
                   else "+$add ml added" + (if (add < ml) " (24 L daily limit)" else "")
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("sip", "Water logged", NotificationManager.IMPORTANCE_HIGH))
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(1, Notification.Builder(this, "sip").setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Sip").setContentText(text).setContentIntent(pi)
            .setAutoCancel(true).setTimeoutAfter(4000).build())
    }
}
