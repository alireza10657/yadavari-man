
package ir.alireza.yadavari

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.time.LocalDate

class MainActivity : Activity() {
    private lateinit var web: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        AlarmReceiver.createChannel(this)

        if (Build.VERSION.SDK_INT >= 31) {
            val am = getSystemService(AlarmManager::class.java)
            if (!am.canScheduleExactAlarms()) {
                AlertDialog.Builder(this)
                    .setTitle("فعال‌سازی اعلان دقیق")
                    .setMessage("برای اینکه یادآوری‌ها دقیقاً در زمان تعیین‌شده نمایش داده شوند، مجوز Alarms & reminders را فعال کن.")
                    .setNegativeButton("بعداً", null)
                    .setPositiveButton("تنظیم مجوز") { _, _ ->
                        try {
                            startActivity(
                                Intent(
                                    Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                    Uri.parse("package:$packageName")
                                )
                            )
                        } catch (e: Exception) {
                        }
                    }
                    .show()
            }
        }

        if (
            Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                44
            )
        }

        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = true
        web.settings.allowContentAccess = true

        web.addJavascriptInterface(ReminderBridge(this), "AndroidReminder")
        web.webViewClient = WebViewClient()

        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
    }

    override fun onBackPressed() {
        if (web.canGoBack()) {
            web.goBack()
        } else {
            super.onBackPressed()
        }
    }
}

class ReminderBridge(private val ctx: Context) {

    @JavascriptInterface
    fun sync(raw: String) {
        try {
            val arr = JSONArray(raw)

            AlarmReceiver.cancelAll(ctx)

            val prefs = ctx.getSharedPreferences(
                "alarms",
                Context.MODE_PRIVATE
            )

            prefs.edit().putString("items", arr.toString()).apply()

            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val at = o.optLong("at")

                if (at > System.currentTimeMillis()) {
                    AlarmReceiver.schedule(ctx, o)
                }
            }
        } catch (e: Exception) {
        }
    }
}

object AlarmReceiver : BroadcastReceiver() {

    const val CHANNEL = "yadavari_alerts"

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val title = intent.getStringExtra("title") ?: "یادآوری"
        val note = intent.getStringExtra("note") ?: ""
        val repeat = intent.getStringExtra("repeat") ?: "none"
        val scheduledAt = intent.getLongExtra(
            "at",
            System.currentTimeMillis()
        )

        createChannel(context)

        val launch = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(
                note.ifBlank { "زمان انجام یادآوری کارها رسیده است" }
            )
            .setContentIntent(launch)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setPriority(Notification.PRIORITY_HIGH)
            .build()

        val nm = context.getSystemService(NotificationManager::class.java)
        nm.notify(id.hashCode(), notification)

        if (
            repeat == "daily" ||
            repeat == "weekly" ||
            repeat == "monthly" ||
            repeat == "yearly"
        ) {
            val next = nextOccurrence(scheduledAt, repeat)

            val o = JSONObject()
                .put("id", id)
                .put("title", title)
                .put("note", note)
                .put("at", next)
                .put("repeat", repeat)

            persistNext(context, id, next)
            schedule(context, o)
        }
    }

    fun createChannel(c: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL,
                "یادآوری‌های شخصی",
                NotificationManager.IMPORTANCE_HIGH
            )

            channel.description = "اعلان زمان یادآوری کارها"

            c.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    fun schedule(c: Context, o: JSONObject) {
        try {
            val id = o.getString("id")

            val intent = Intent(c, AlarmReceiver::class.java)
                .putExtra("id", id)
                .putExtra("title", o.optString("title"))
                .putExtra("note", o.optString("note"))
                .putExtra("repeat", o.optString("repeat", "none"))
                .putExtra("at", o.optLong("at"))

            val pi = PendingIntent.getBroadcast(
                c,
                id.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val am = c.getSystemService(AlarmManager::class.java)
            val time = o.optLong("at")

            if (
                Build.VERSION.SDK_INT >= 31 &&
                !am.canScheduleExactAlarms()
            ) {
                am.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    time,
                    pi
                )
            } else if (Build.VERSION.SDK_INT >= 23) {
                am.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    time,
                    pi
                )
            } else {
                am.setExact(
                    AlarmManager.RTC_WAKEUP,
                    time,
                    pi
                )
            }
        } catch (e: Exception) {
        }
    }

    private fun nextOccurrence(
        timestamp: Long,
        repeat: String
    ): Long {

        val c = Calendar.getInstance().apply {
            timeInMillis = timestamp
        }

        when (repeat) {
            "daily" -> c.add(Calendar.DAY_OF_MONTH, 1)

            "weekly" -> c.add(Calendar.WEEK_OF_YEAR, 1)

            "monthly", "yearly" -> {
                val j = g2j(
                    c.get(Calendar.YEAR),
                    c.get(Calendar.MONTH) + 1,
                    c.get(Calendar.DAY_OF_MONTH)
                )

                var jy = j[0]
                var jm = j[1]
                val jd = j[2]

                if (repeat == "monthly") {
                    jm++
                    if (jm > 12) {
                        jm = 1
                        jy++
                    }
                } else {
                    jy++
                }

                val day = jd.coerceAtMost(
                    jalaliMonthLength(jy, jm)
                )

                val g = j2g(jy, jm, day)

                c.set(Calendar.DAY_OF_MONTH, 1)
                c.set(Calendar.YEAR, g[0])
                c.set(Calendar.MONTH, g[1] - 1)
                c.set(Calendar.DAY_OF_MONTH, g[2])
            }
        }

        return c.timeInMillis
    }

    private fun persistNext(
        context: Context,
        id: String,
        next: Long
    ) {
        try {
            val prefs = context.getSharedPreferences(
                "alarms",
                Context.MODE_PRIVATE
            )

            val arr = JSONArray(prefs.getString("items", "[]"))

            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)

                if (o.optString("id") == id) {
                    o.put("at", next)
                }
            }

            prefs.edit().putString("items", arr.toString()).apply()
        } catch (e: Exception) {
        }
    }

    private fun jalaliMonthLength(y: Int, m: Int): Int =
        when {
            m <= 6 -> 31
            m <= 11 -> 30
            jalaliYearDays(y) == 365 -> 29
            else -> 30
        }

    private fun jalaliYearDays(y: Int): Int {
        val a = j2g(y, 1, 1)
        val b = j2g(y + 1, 1, 1)

        return (
            LocalDate.of(b[0], b[1], b[2]).toEpochDay() -
            LocalDate.of(a[0], a[1], a[2]).toEpochDay()
        ).toInt()
    }

    private fun g2j(
        gy0: Int,
        gm: Int,
        gd: Int
    ): IntArray {

        val gdm = intArrayOf(
            0, 31, 59, 90, 120, 151,
            181, 212, 243, 273, 304, 334
        )

        val gy2 = if (gm > 2) gy0 + 1 else gy0

        var days = 355666 +
            365 * gy0 +
            Math.floorDiv(gy2 + 3, 4) -
            Math.floorDiv(gy2 + 99, 100) +
            Math.floorDiv(gy2 + 399, 400) +
            gd +
            gdm[gm - 1]

        var jy = -1595 + 33 * Math.floorDiv(days, 12053)

        days %= 12053

        jy += 4 * Math.floorDiv(days, 1461)
        days %= 1461

        if (days > 365) {
            jy += Math.floorDiv(days - 1, 365)
            days = (days - 1) % 365
        }

        val jm = if (days < 186) {
            1 + Math.floorDiv(days, 31)
        } else {
            7 + Math.floorDiv(days - 186, 30)
        }

        val jd = 1 + if (days < 186) {
            days % 31
        } else {
            (days - 186) % 30
        }

        return intArrayOf(jy, jm, jd)
    }

    private fun j2g(
        jy0: Int,
        jm: Int,
        jd: Int
    ): IntArray {

        val jy = jy0 + 1595

        var days = -355668 +
            365 * jy +
            Math.floorDiv(jy, 33) * 8 +
            Math.floorDiv((jy % 33) + 3, 4) +
            jd +
            (
                if (jm < 7) {
                    (jm - 1) * 31
                } else {
                    (jm - 7) * 30 + 186
                }
            )

        var gy = 400 * Math.floorDiv(days, 146097)
        days %= 146097

        if (days > 36524) {
            gy += 100 * Math.floorDiv(--days, 36524)
            days %= 36524

            if (days >= 365) {
                days++
            }
        }

        gy += 4 * Math.floorDiv(days, 1461)
        days %= 1461

        if (days > 365) {
            gy += Math.floorDiv(days - 1, 365)
            days = (days - 1) % 365
        }

        var gd = days + 1

        val sal = intArrayOf(
            0, 31,
            if (gy % 4 == 0 && gy % 100 != 0 || gy % 400 == 0) 29 else 28,
            31, 30, 31, 30, 31, 31, 30, 31, 30, 31
        )

        var gm = 1

        while (gm <= 12 && gd > sal[gm]) {
            gd -= sal[gm]
            gm++
        }

        return intArrayOf(gy, gm, gd)
    }

    fun cancelAll(c: Context) {
        val prefs = c.getSharedPreferences(
            "alarms",
            Context.MODE_PRIVATE
        )

        val arr = JSONArray(prefs.getString("items", "[]"))
        val am = c.getSystemService(AlarmManager::class.java)

        for (i in 0 until arr.length()) {
            val id = arr.getJSONObject(i).optString("id")

            val pi = PendingIntent.getBroadcast(
                c,
                id.hashCode(),
                Intent(c, AlarmReceiver::class.java),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )

            if (pi != null) {
                am.cancel(pi)
            }
        }
    }

    fun reschedule(c: Context) {
        val arr = JSONArray(
            c.getSharedPreferences("alarms", Context.MODE_PRIVATE)
                .getString("items", "[]")
        )

        for (i in 0 until arr.length()) {
            schedule(c, arr.getJSONObject(i))
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent
    ) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            AlarmReceiver.reschedule(context)
        }
    }
}
