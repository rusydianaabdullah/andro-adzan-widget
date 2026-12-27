package com.rusydiana.adzantime.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.os.LocaleListCompat
import com.rusydiana.adzantime.alarm.AdzanNotifier
import com.rusydiana.adzantime.alarm.AdzanScheduler
import com.rusydiana.adzantime.alarm.AdzanService
import com.rusydiana.adzantime.data.Settings
import com.rusydiana.adzantime.widget.AdzanWidgetProvider

class MainActivity : AppCompatActivity() {

    private val locationPermission = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.any { it }) onLocationPermissionGranted?.invoke()
    }

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private var onLocationPermissionGranted: (() -> Unit)? = null

    /** Set by the month widget and by an incoming file; the app shows the calendar and clears it. */
    private var calendarRequested by mutableStateOf(false)

    /** A calendar file another app handed over, waiting for the calendar tab to read it. */
    private var incomingFile by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyLanguage(Settings.get(this).language)
        AdzanNotifier.ensureChannels(this)
        requestNotificationPermissionIfNeeded()
        silenceAdzanIfAsked(intent)
        // A rotation, or a return from the recents list, replays an intent already dealt with.
        val isReplay = savedInstanceState != null ||
            intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (!isReplay) openCalendarIfAsked(intent)

        setContent {
            AdzanTheme {
                AdzanApp(
                    onRequestLocationPermission = { onGranted ->
                        onLocationPermissionGranted = onGranted
                        locationPermission.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                            )
                        )
                    },
                    onOpenExactAlarmSettings = ::openExactAlarmSettings,
                    onOpenAppSettings = ::openAppSettings,
                    onOpenNotificationSettings = ::openNotificationSettings,
                    onOpenBatterySettings = ::openBatterySettings,
                    onOpenFullScreenIntentSettings = ::openFullScreenIntentSettings,
                    onVisitSupport = ::openSupportSite,
                    onLanguageChanged = ::applyLanguage,
                    calendarRequested = calendarRequested,
                    onCalendarShown = { calendarRequested = false },
                    incomingFile = incomingFile,
                    onFileTaken = { incomingFile = null },
                    onDownloadHolidays = ::openHolidayDownload,
                )
            }
        }
    }

    /**
     * The activity is `singleTop`, so a tap on the adzan notification while the app is already
     * open arrives here rather than through [onCreate].
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        silenceAdzanIfAsked(intent)
        openCalendarIfAsked(intent)
    }

    private fun openCalendarIfAsked(intent: Intent) {
        val file = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND ->
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ACTION_OPEN_CALENDAR -> null
            else -> return
        }
        // Only content: a file: path would be opened with this app's own access rights.
        incomingFile = file?.takeIf { it.scheme == "content" }
        calendarRequested = true
    }

    /** Opening the adzan notification is answering it; the adzan stops with the tap. */
    private fun silenceAdzanIfAsked(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_STOP_ADZAN, false) != true) return
        AdzanService.stop(this)
        // Otherwise a later rotation or restore replays the stop against the next adzan.
        intent.removeExtra(EXTRA_STOP_ADZAN)
    }

    override fun onStop() {
        super.onStop()
        // Any setting the user touched changes the schedule, so rebuild it on the way out.
        AdzanScheduler.rescheduleAll(this)
        AdzanWidgetProvider.refreshAll(this)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /**
     * Android 14+ only: the per-app switch that lets a notification take over the screen. On
     * older releases the grant comes with the manifest permission, so there is nothing to open.
     */
    private fun openFullScreenIntentSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        runCatching {
            startActivity(
                Intent(
                    AndroidSettings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                    Uri.parse("package:$packageName"),
                )
            )
        }.onFailure { openAppSettings() }
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        runCatching {
            startActivity(
                Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                    .setData(Uri.parse("package:$packageName"))
            )
        }
    }

    /** Straight to the adzan channel, where a muted channel is switched back on. */
    private fun openNotificationSettings() {
        val opened = runCatching {
            startActivity(
                Intent(AndroidSettings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, packageName)
                    .putExtra(AndroidSettings.EXTRA_CHANNEL_ID, AdzanNotifier.CHANNEL_ADZAN)
            )
        }.isSuccess
        if (!opened) {
            runCatching {
                startActivity(
                    Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, packageName)
                )
            }
        }
    }

    /**
     * Aggressive battery savers are the usual reason an exact alarm never wakes the phone,
     * so the About screen offers the exemption directly.
     */
    private fun openBatterySettings() {
        // The direct dialog is one tap, but some ROMs remove it; the system-wide list is
        // always there as the fallback.
        val asked = runCatching {
            startActivity(
                Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:$packageName"))
            )
        }.isSuccess
        if (!asked) {
            runCatching {
                startActivity(Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
    }

    private fun openAppSettings() {
        runCatching {
            startActivity(
                Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.parse("package:$packageName"))
            )
        }
    }

    /** Opens in the user's browser, outside the app, like [openHolidayDownload]. */
    private fun openSupportSite() {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SUPPORT_URL)))
        }
    }

    /**
     * The browser does the downloading and hands the file back through the manifest's VIEW
     * filter, which is what lets the holidays stay current without the INTERNET permission.
     */
    private fun openHolidayDownload() {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(HOLIDAYS_URL)))
        }
    }

    private fun applyLanguage(tag: String) {
        val locales = if (tag == "system") {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(tag)
        }
        AppCompatDelegate.setApplicationLocales(locales)
    }

    companion object {
        /** Set by the adzan notification's content intent — see [AdzanNotifier.notifyPrayer]. */
        const val EXTRA_STOP_ADZAN = "stop_adzan"

        /** Opens the calendar tab; the month widget's tap. */
        const val ACTION_OPEN_CALENDAR = "com.rusydiana.adzantime.OPEN_CALENDAR"

        // Google's public calendar of official Indonesian holidays, as an .ics download.
        private const val HOLIDAYS_URL = "https://calendar.google.com/calendar/ical/" +
            "id.indonesian.official%23holiday%40group.v.calendar.google.com/public/basic.ics"

        // The tag tells us the visitor came from the Play Store build of the app.
        private const val SUPPORT_URL = "https://larus.id/inquiry?fr=google-playstore"
    }
}
