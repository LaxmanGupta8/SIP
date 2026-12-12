package com.sip.water

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.Calendar

// Runs about every 15 minutes in the background and decides whether to remind you.
class ReminderWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val p = applicationContext.getSharedPreferences("sip", Context.MODE_PRIVATE)
        if (!p.getBoolean("rem_on", false)) return Result.success()
        var from = p.getInt("rem_from", 420)
        var to = p.getInt("rem_to", 1350)
        if (to <= from) { from = 420; to = 1350 }
        val c = Calendar.getInstance()
        val now = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        if (now < from || now >= to) return Result.success()            // night / sleeping hours: stay quiet
        val day = "${c.get(Calendar.YEAR)}-${c.get(Calendar.MONTH) + 1}-${c.get(Calendar.DAY_OF_MONTH)}"
        val tot = if (p.getString("day", "") == day) p.getInt("tot", 0) else 0
        val goal = p.getInt("goal", 3000)
        if (tot >= goal) return Result.success()                         // goal reached: no reminders
        val expected = goal * (now - from).toFloat() / (to - from)       // where you should be by now
        val ratio = if (expected <= 0f) 1f else tot / expected
        val gap = when {
            ratio < 0.5f -> 45      // far behind: remind often
            ratio < 0.85f -> 90     // a bit behind: remind less often
            else -> return Result.success()                              // on track
        }
        val last = p.getLong("rem_last", 0L)
        if (System.currentTimeMillis() - last < gap * 60_000L - 60_000L) return Result.success()

        val msg = if (ratio < 0.5f) "You're well behind today's goal: $tot of $goal ml. Time for a glass of water!"
                  else "A little behind: $tot of $goal ml so far. Have some water!"
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("sip_rem", "Water reminders", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(applicationContext, 0, Intent(applicationContext, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(2, Notification.Builder(applicationContext, "sip_rem").setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Time to drink water").setContentText(msg)
            .setStyle(Notification.BigTextStyle().bigText(msg)).setContentIntent(pi).setAutoCancel(true).build())
        p.edit().putLong("rem_last", System.currentTimeMillis()).apply()
        return Result.success()
    }
}
