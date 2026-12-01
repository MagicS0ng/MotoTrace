package com.mototrace.app.compat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import com.mototrace.app.MainActivity
import com.mototrace.app.MotoTraceApp
import com.mototrace.app.R
import com.mototrace.app.data.DistanceUnitSystem
import com.mototrace.app.domain.RideStateMachine
import com.mototrace.app.service.PassiveTrackingService
import com.mototrace.app.service.TrackingRuntimeState
import com.mototrace.app.ui.UiFormatters
import java.util.Locale

data class LiveNotificationSpec(
    val shouldPromote: Boolean,
    val chipText: String?,
    val chipBgArgb: Int,
    val showChronometer: Boolean,
    val chronometerBaseMs: Long,
    val progressPermille: Int
)

/**
 * Standard Android Foreground Service & Android 16+ Promoted Ongoing Notification (Live Updates)
 * builder — strictly uses standard Android framework APIs (`Notification.ProgressStyle`,
 * `setRequestPromotedOngoing`, `setShortCriticalText(String)`, `canPostPromotedNotifications`,
 * `ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS`) and XML string resources, with zero OEM hardcoding.
 */
object LiveNotificationHelper {

    const val CHANNEL_LIVE_RIDE = "mototrace_live_ride_v3"
    const val CHANNEL_QUIET_STANDBY = "mototrace_standby_v2"
    const val EXTRA_FROM_LIVE_NOTIFICATION = "from_live_notification"

    const val COLOR_TERRACOTTA = 0xFFE05624.toInt()
    const val COLOR_PAUSED_AMBER = 0xFFD97706.toInt()
    const val COLOR_READY_CHARCOAL = 0xFF25272C.toInt()

    private const val PROGRESS_SCALE_MAX = 1_000
    private const val MIN_VISIBLE_PROGRESS = 45
    private const val NOTIF_LOG_THROTTLE_MS = 60_000L
    private val STAGE_HORIZONS_METERS = doubleArrayOf(
        10_000.0, 30_000.0, 60_000.0, 120_000.0, 250_000.0, 500_000.0, 1_000_000.0
    )

    @Volatile
    private var lastLoggedNotifSignature: String? = null
    @Volatile
    private var lastLoggedNotifAtMs: Long = 0L

    private fun resolveUnitSystem(context: Context?): DistanceUnitSystem {
        val app = context?.applicationContext as? MotoTraceApp
        val locale = context?.resources?.configuration?.locales?.get(0) ?: Locale.getDefault()
        return app?.mapConfigStore?.config?.value?.unitMode?.resolve(locale)
            ?: if (context != null) DistanceUnitSystem.fromLocale(locale) else DistanceUnitSystem.METRIC
    }

    /**
     * Formats compact status chip text strictly <= 7 characters so Android 16+ Live Update pills
     * and lockscreen capsules never truncate or fall back to icon-only mode.
     */
    fun formatCompactKmChip(
        distanceMeters: Double,
        context: Context? = null,
        unitSystem: DistanceUnitSystem = resolveUnitSystem(context)
    ): String {
        val dist = UiFormatters.metersToMajorDistance(distanceMeters, unitSystem)
        return when (unitSystem) {
            DistanceUnitSystem.METRIC -> when {
                dist < 100.0 -> context?.getString(R.string.notif_chip_km_decimal, dist)
                    ?: String.format(Locale.US, "%.1fkm", dist)
                dist < 10_000.0 -> context?.getString(R.string.notif_chip_km_int, dist.toInt())
                    ?: String.format(Locale.US, "%dkm", dist.toInt())
                else -> context?.getString(R.string.notif_chip_km_max) ?: "9999km"
            }
            DistanceUnitSystem.IMPERIAL -> when {
                dist < 100.0 -> context?.getString(R.string.notif_chip_mi_decimal, dist)
                    ?: String.format(Locale.US, "%.1fmi", dist)
                dist < 10_000.0 -> context?.getString(R.string.notif_chip_mi_int, dist.toInt())
                    ?: String.format(Locale.US, "%dmi", dist.toInt())
                else -> context?.getString(R.string.notif_chip_mi_max) ?: "9999mi"
            }
        }
    }

    /**
     * Maps open-ended tour distance into a smooth 0..1000 stage progress value so standard
     * `Notification.ProgressStyle` renders an active progress bar & route tracker icon.
     */
    fun computeStageProgressPermille(distanceMeters: Double): Int {
        val d = distanceMeters.coerceAtLeast(0.0)
        val horizon = STAGE_HORIZONS_METERS.firstOrNull { d < it * 0.92 }
            ?: (d * 1.15).coerceAtLeast(1_000_000.0)
        val raw = ((d / horizon) * PROGRESS_SCALE_MAX).toInt()
        return raw.coerceIn(MIN_VISIBLE_PROGRESS, PROGRESS_SCALE_MAX - 35)
    }

    /**
     * Pure deterministic specification builder:
     * - Promotes to Live Update ONLY during confirmed active rides ([RideStateMachine.Phase.RECORDING]
     *   or [RideStateMachine.Phase.PAUSED]).
     * - NEVER promotes in [RideStateMachine.Phase.IDLE] (even when Bluetooth headset is connected)
     *   or [RideStateMachine.Phase.CANDIDATE], preventing false "already riding" status pills.
     */
    fun buildSpec(state: TrackingRuntimeState, context: Context? = null): LiveNotificationSpec {
        return when (state.phase) {
            RideStateMachine.Phase.RECORDING -> {
                val startMs = state.activeRideStartMs ?: 0L
                LiveNotificationSpec(
                    shouldPromote = true,
                    chipText = formatCompactKmChip(state.liveDistanceMeters, context),
                    chipBgArgb = COLOR_TERRACOTTA,
                    showChronometer = startMs > 0L,
                    chronometerBaseMs = startMs,
                    progressPermille = computeStageProgressPermille(state.liveDistanceMeters)
                )
            }

            RideStateMachine.Phase.PAUSED -> {
                LiveNotificationSpec(
                    shouldPromote = true,
                    chipText = context?.getString(R.string.notif_chip_paused)
                        ?: formatCompactKmChip(state.liveDistanceMeters, null),
                    chipBgArgb = COLOR_PAUSED_AMBER,
                    showChronometer = false,
                    chronometerBaseMs = state.lastFixTimeMs ?: state.activeRideStartMs ?: 0L,
                    progressPermille = computeStageProgressPermille(state.liveDistanceMeters)
                )
            }

            RideStateMachine.Phase.CANDIDATE -> {
                LiveNotificationSpec(
                    shouldPromote = false,
                    chipText = null,
                    chipBgArgb = COLOR_READY_CHARCOAL,
                    showChronometer = false,
                    chronometerBaseMs = 0L,
                    progressPermille = 0
                )
            }

            RideStateMachine.Phase.IDLE -> {
                LiveNotificationSpec(
                    shouldPromote = false,
                    chipText = null,
                    chipBgArgb = COLOR_READY_CHARCOAL,
                    showChronometer = false,
                    chronometerBaseMs = 0L,
                    progressPermille = 0
                )
            }
        }
    }

    fun isLiveUpdateSupportedByPlatform(): Boolean = Build.VERSION.SDK_INT >= 36

    fun areAppNotificationsEnabled(context: Context): Boolean {
        if (!PermissionCompatHelper.inspect(context).hasNotifications) return false
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return true
        return nm.areNotificationsEnabled()
    }

    /**
     * Checks via standard Android 16 [NotificationManager.canPostPromotedNotifications] and channel
     * importance whether the system currently allows this app to surface Live Updates / lockscreen capsules.
     */
    fun canPostPromotedLiveUpdates(context: Context): Boolean {
        if (!areAppNotificationsEnabled(context)) return false
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = nm.getNotificationChannel(CHANNEL_LIVE_RIDE)
            if (ch != null && ch.importance < NotificationManager.IMPORTANCE_DEFAULT) {
                return false
            }
        }
        if (Build.VERSION.SDK_INT < 36) return true
        return runCatching {
            NotificationManager::class.java
                .getMethod("canPostPromotedNotifications")
                .invoke(nm) as? Boolean ?: true
        }.getOrDefault(true)
    }

    fun isDeveloperOptionsEnabled(context: Context): Boolean {
        return runCatching {
            Settings.Global.getInt(
                context.contentResolver,
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
                0
            ) == 1
        }.getOrDefault(false)
    }

    fun openDeveloperOptions(context: Context) {
        val openedDev = if (isDeveloperOptionsEnabled(context)) {
            runCatching {
                val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        } else {
            false
        }
        if (!openedDev) {
            openLiveUpdateSettings(context)
        }
    }

    /**
     * Produces a multi-line human-readable inspection of system Live Update eligibility
     * for diagnostic export on Android 16+ / One UI 8+ devices.
     */
    fun inspectSystemDiagnostics(context: Context): String {
        val hasRuntimePerm = PermissionCompatHelper.inspect(context).hasNotifications
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val appEnabled = nm?.areNotificationsEnabled() ?: true
        val liveChDesc = if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = nm.getNotificationChannel(CHANNEL_LIVE_RIDE)
            if (ch == null) "not_created_yet"
            else "imp=${ch.importance}, lockVis=${ch.lockscreenVisibility}"
        } else {
            "pre_oreo"
        }
        val standbyChDesc = if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = nm.getNotificationChannel(CHANNEL_QUIET_STANDBY)
            if (ch == null) "not_created_yet"
            else "imp=${ch.importance}"
        } else {
            "pre_oreo"
        }
        val api36PromoAllowed = if (Build.VERSION.SDK_INT >= 36 && nm != null) {
            runCatching {
                (NotificationManager::class.java
                    .getMethod("canPostPromotedNotifications")
                    .invoke(nm) as? Boolean)?.toString() ?: "null"
            }.getOrElse { "err:${it.javaClass.simpleName}" }
        } else {
            "n/a(sdk=${Build.VERSION.SDK_INT})"
        }
        return buildString {
            appendLine("postNotifPerm      : $hasRuntimePerm (appNotifEnabled=$appEnabled)")
            appendLine("liveRideChannel    : $liveChDesc")
            appendLine("standbyChannel     : $standbyChDesc")
            appendLine("canPostPromoted    : $api36PromoAllowed")
            append("devOptionsEnabled  : ${isDeveloperOptionsEnabled(context)}")
        }
    }

    /**
     * Opens the exact system settings page blocking Live Updates:
     * - Overall app notifications disabled -> `ACTION_APP_NOTIFICATION_SETTINGS`
     * - Live Ride channel minimized/muted -> `ACTION_CHANNEL_NOTIFICATION_SETTINGS`
     * - Android 16+ Promoted Ongoing Notifications disabled -> `ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS`
     */
    fun openLiveUpdateSettings(context: Context) {
        ensureNotificationChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

        if (nm != null && !nm.areNotificationsEnabled()) {
            val openedAppNotif = runCatching {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (openedAppNotif) return
        }

        if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = nm.getNotificationChannel(CHANNEL_LIVE_RIDE)
            if (ch != null && ch.importance < NotificationManager.IMPORTANCE_DEFAULT) {
                val openedChannel = runCatching {
                    val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL_LIVE_RIDE)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (openedChannel) return
            }
        }

        if (Build.VERSION.SDK_INT >= 36) {
            val launched = runCatching {
                val promoAction = Settings::class.java
                    .getField("ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS")
                    .get(null) as String
                val intent = Intent(promoAction).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (launched) return
        }

        runCatching {
            val fallback = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(fallback)
        }.onFailure {
            RomKeepAliveHelper.openAppSettings(context)
        }
    }

    fun ensureNotificationChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val activeChannelIds = setOf(CHANNEL_LIVE_RIDE, CHANNEL_QUIET_STANDBY)
        runCatching {
            nm.notificationChannels
                .map { it.id }
                .filter { it !in activeChannelIds && it != NotificationChannel.DEFAULT_CHANNEL_ID }
                .forEach { staleId -> nm.deleteNotificationChannel(staleId) }
        }

        // Silent IMPORTANCE_HIGH channel required so Android 16+ & One UI surface status-bar chips
        // and lockscreen Live Update cards without emitting any sound or vibration.
        val liveChannel = NotificationChannel(
            CHANNEL_LIVE_RIDE,
            context.getString(R.string.notif_channel_live_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notif_channel_live_desc)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val standbyChannel = NotificationChannel(
            CHANNEL_QUIET_STANDBY,
            context.getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.notif_channel_desc)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        nm.createNotificationChannels(listOf(liveChannel, standbyChannel))
    }

    fun buildForegroundNotification(
        context: Context,
        state: TrackingRuntimeState
    ): Notification {
        val spec = buildSpec(state, context)
        val (primaryTitle, secondaryText) = resolveNotificationCopy(context, state)
        val channelId = if (spec.shouldPromote) CHANNEL_LIVE_RIDE else CHANNEL_QUIET_STANDBY

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_FROM_LIVE_NOTIFICATION, true)
        }
        val openAppPi = PendingIntent.getActivity(
            context,
            10,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val category = if (spec.shouldPromote) resolvePromotedCategory() else Notification.CATEGORY_SERVICE

        val builder = Notification.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_moto_route)
            .setContentTitle(primaryTitle)
            .setContentText(secondaryText)
            .setContentIntent(openAppPi)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setColor(spec.chipBgArgb)
            .setColorized(false) // Strictly required false for Notification.hasPromotableCharacteristics()
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(category)

        val appliedProgressStyle = if (spec.shouldPromote && Build.VERSION.SDK_INT >= 36) {
            applyApi36ProgressStyle(context, builder, spec)
        } else {
            false
        }
        if (!appliedProgressStyle) {
            builder.setStyle(Notification.BigTextStyle().bigText(secondaryText))
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }

        if (spec.showChronometer && spec.chronometerBaseMs > 0L) {
            builder.setWhen(spec.chronometerBaseMs)
            builder.setShowWhen(true)
            builder.setUsesChronometer(true)
        } else if (spec.shouldPromote) {
            val baseWhen = spec.chronometerBaseMs.takeIf { it > 0L } ?: System.currentTimeMillis()
            builder.setWhen(baseWhen)
            builder.setShowWhen(true)
            builder.setUsesChronometer(false)
        } else {
            builder.setShowWhen(false)
            builder.setUsesChronometer(false)
        }

        when {
            state.activeRideId != null && state.phase == RideStateMachine.Phase.RECORDING -> {
                builder.addAction(
                    buildServiceAction(
                        context = context,
                        requestCode = 11,
                        iconRes = R.drawable.ic_stat_pause,
                        label = context.getString(R.string.notif_action_pause),
                        action = PassiveTrackingService.ACTION_PAUSE_RIDE
                    )
                )
                builder.addAction(
                    buildServiceAction(
                        context = context,
                        requestCode = 12,
                        iconRes = R.drawable.ic_stat_stop,
                        label = context.getString(R.string.notif_action_finish),
                        action = PassiveTrackingService.ACTION_FINISH_RIDE
                    )
                )
            }

            state.activeRideId != null && state.phase == RideStateMachine.Phase.PAUSED -> {
                builder.addAction(
                    buildServiceAction(
                        context = context,
                        requestCode = 13,
                        iconRes = R.drawable.ic_stat_play,
                        label = context.getString(R.string.notif_action_resume),
                        action = PassiveTrackingService.ACTION_RESUME_RIDE
                    )
                )
                builder.addAction(
                    buildServiceAction(
                        context = context,
                        requestCode = 12,
                        iconRes = R.drawable.ic_stat_stop,
                        label = context.getString(R.string.notif_action_finish),
                        action = PassiveTrackingService.ACTION_FINISH_RIDE
                    )
                )
            }

            else -> {
                builder.addAction(
                    buildServiceAction(
                        context = context,
                        requestCode = 14,
                        iconRes = R.drawable.ic_stat_play,
                        label = context.getString(R.string.notif_action_manual_start),
                        action = PassiveTrackingService.ACTION_FORCE_START_RIDE
                    )
                )
                builder.addAction(
                    buildServiceAction(
                        context = context,
                        requestCode = 15,
                        iconRes = R.drawable.ic_stat_pause,
                        label = context.getString(R.string.notif_action_stop),
                        action = PassiveTrackingService.ACTION_STOP_SERVICE
                    )
                )
            }
        }

        val promoOutcome = applyApi36LivePromotionFlags(builder, spec)
        val built = builder.build()
        logNotificationBuildIfNeeded(context, state, spec, channelId, appliedProgressStyle, promoOutcome, built)
        return built
    }

    private fun logNotificationBuildIfNeeded(
        context: Context,
        state: TrackingRuntimeState,
        spec: LiveNotificationSpec,
        channelId: String,
        appliedProgressStyle: Boolean,
        promoOutcome: String,
        built: Notification
    ) {
        val nowMs = System.currentTimeMillis()
        val sig = "${state.phase}|${spec.shouldPromote}|${state.isBluetoothExclusiveMode}|${state.isSelectedHeadsetConnected}"
        if (sig == lastLoggedNotifSignature && (nowMs - lastLoggedNotifAtMs) < NOTIF_LOG_THROTTLE_MS) {
            return
        }
        lastLoggedNotifSignature = sig
        lastLoggedNotifAtMs = nowMs

        val api36Verify = if (Build.VERSION.SDK_INT >= 36) {
            val promotable = runCatching {
                Notification::class.java.getMethod("hasPromotableCharacteristics").invoke(built) as? Boolean
            }.getOrNull()
            val reqOngoing = runCatching {
                Notification::class.java.getMethod("isRequestPromotedOngoing").invoke(built) as? Boolean
            }.getOrNull()
            "hasPromotableChars=$promotable, isReqPromoted=$reqOngoing, canPostLive=${canPostPromotedLiveUpdates(context)}"
        } else {
            "sdk=${Build.VERSION.SDK_INT}"
        }

        DiagnosticLogManager.log(
            "NOTIF",
            "Posted phase=${state.phase}, promote=${spec.shouldPromote}, ch=$channelId, chip=${spec.chipText ?: "-"}, prog=${spec.progressPermille}, progStyle=$appliedProgressStyle, flags=[$promoOutcome], verify=[$api36Verify]",
            nowMs
        )
    }

    private fun resolveNotificationCopy(
        context: Context,
        state: TrackingRuntimeState
    ): Pair<String, String> {
        val unitSys = resolveUnitSystem(context)
        val distLabel = UiFormatters.formatDistanceShort(context, state.liveDistanceMeters, unitSys)
        return when (state.phase) {
            RideStateMachine.Phase.RECORDING -> {
                val sep = context.getString(R.string.notif_part_sep)
                val altPart = if (state.liveMaxAltM > 1.0) {
                    val altVal = UiFormatters.metersToElevationValue(state.liveMaxAltM, unitSys)
                    when (unitSys) {
                        DistanceUnitSystem.METRIC -> context.getString(R.string.notif_recording_alt_part, altVal)
                        DistanceUnitSystem.IMPERIAL -> context.getString(R.string.notif_recording_alt_part_ft, altVal)
                    }
                } else {
                    null
                }
                val actionOrBt = if (state.isSelectedHeadsetConnected) {
                    context.getString(R.string.notif_recording_bt_part)
                } else {
                    context.getString(R.string.notif_recording_action_hint)
                }
                val secondary = listOfNotNull(altPart, actionOrBt).joinToString(sep)
                context.getString(R.string.notif_recording_title, distLabel) to secondary
            }

            RideStateMachine.Phase.PAUSED -> {
                context.getString(R.string.notif_paused_title, distLabel) to
                    context.getString(R.string.notif_paused_text)
            }

            RideStateMachine.Phase.CANDIDATE -> {
                val dispLabel = UiFormatters.formatDisplacement(context, state.candidateMeters, unitSys)
                context.getString(R.string.notif_candidate_title) to
                    context.getString(R.string.notif_candidate_text, dispLabel)
            }

            RideStateMachine.Phase.IDLE -> {
                when {
                    state.isSelectedHeadsetConnected ->
                        context.getString(R.string.notif_idle_bt_connected_title) to
                            context.getString(R.string.notif_idle_bt_connected_text)

                    state.isBluetoothExclusiveMode ->
                        context.getString(R.string.notif_idle_bt_exclusive_title) to
                            context.getString(R.string.notif_idle_bt_exclusive_text)

                    else ->
                        context.getString(R.string.notif_idle_title) to
                            context.getString(R.string.notif_idle_text)
                }
            }
        }
    }

    private fun resolvePromotedCategory(): String {
        if (Build.VERSION.SDK_INT >= 36) {
            val progressCat = runCatching {
                Notification::class.java.getField("CATEGORY_PROGRESS").get(null) as? String
            }.getOrNull()
            if (!progressCat.isNullOrBlank()) return progressCat
        }
        return Notification.CATEGORY_NAVIGATION
    }

    /**
     * Applies Android 16 (`API 36`) standard `Notification.ProgressStyle` so Live Updates and
     * lockscreen progress bars (including One UI 8+ Now Bar) render native route progress.
     */
    private fun applyApi36ProgressStyle(
        context: Context,
        builder: Notification.Builder,
        spec: LiveNotificationSpec
    ): Boolean = runCatching {
        val styleCls = Class.forName("android.app.Notification\$ProgressStyle")
        val segmentCls = Class.forName("android.app.Notification\$ProgressStyle\$Segment")

        val styleObj = styleCls.getDeclaredConstructor().newInstance() as Notification.Style
        styleCls.getMethod("setStyledByProgress", Boolean::class.javaPrimitiveType)
            .invoke(styleObj, true)

        val segmentObj = segmentCls.getDeclaredConstructor(Int::class.javaPrimitiveType)
            .newInstance(PROGRESS_SCALE_MAX)
        segmentCls.getMethod("setColor", Int::class.javaPrimitiveType)
            .invoke(segmentObj, spec.chipBgArgb)

        styleCls.getMethod("addProgressSegment", segmentCls)
            .invoke(styleObj, segmentObj)
        styleCls.getMethod("setProgress", Int::class.javaPrimitiveType)
            .invoke(styleObj, spec.progressPermille)
        styleCls.getMethod("setProgressTrackerIcon", Icon::class.java)
            .invoke(styleObj, Icon.createWithResource(context, R.drawable.ic_stat_moto_route))

        builder.setStyle(styleObj)
        true
    }.getOrDefault(false)

    /**
     * Invokes Android 16 (`API 36`) `setRequestPromotedOngoing(boolean)` and
     * `setShortCriticalText(String)` using exact framework parameter types.
     */
    private fun applyApi36LivePromotionFlags(
        builder: Notification.Builder,
        spec: LiveNotificationSpec
    ): String {
        if (Build.VERSION.SDK_INT < 36) return "skip_pre36"

        val extraOk = runCatching {
            val extraKey = Notification::class.java
                .getField("EXTRA_REQUEST_PROMOTED_ONGOING")
                .get(null) as? String
            if (!extraKey.isNullOrBlank()) {
                val extras = Bundle().apply { putBoolean(extraKey, spec.shouldPromote) }
                builder.addExtras(extras)
                true
            } else {
                false
            }
        }.getOrDefault(false)

        val reqOk = runCatching {
            Notification.Builder::class.java
                .getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
                .invoke(builder, spec.shouldPromote)
            "ok"
        }.getOrElse { "err:${it.javaClass.simpleName}" }

        val shortTextOk = if (spec.shouldPromote && !spec.chipText.isNullOrBlank()) {
            runCatching {
                // Note: Android 16 framework signature is strictly setShortCriticalText(java.lang.String)
                Notification.Builder::class.java
                    .getMethod("setShortCriticalText", String::class.java)
                    .invoke(builder, spec.chipText)
                "ok"
            }.getOrElse { "err:${it.javaClass.simpleName}" }
        } else {
            "none"
        }

        return "extra=$extraOk,setPromo=$reqOk,shortText=$shortTextOk"
    }

    private fun buildServiceAction(
        context: Context,
        requestCode: Int,
        iconRes: Int,
        label: String,
        action: String
    ): Notification.Action {
        val pi = PendingIntent.getService(
            context,
            requestCode,
            Intent(context, PassiveTrackingService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Action.Builder(
            Icon.createWithResource(context, iconRes),
            label,
            pi
        ).build()
    }
}
