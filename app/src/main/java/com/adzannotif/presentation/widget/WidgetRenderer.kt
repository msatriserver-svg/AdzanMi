package com.adzannotif.presentation.widget

import android.content.Context
import android.content.res.Configuration
import android.os.SystemClock
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionStartActivity as actionStartActivityIntent
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.color.ColorProvider as DayNightColorProvider
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.adzannotif.MainActivity
import com.adzannotif.R
import com.adzannotif.core.prayer.Prayer
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import java.util.Locale

internal object WidgetRenderer {
    private val navyHeader = dayNight(Color(0xFF0D3B66), Color(0xFF0A2540))
    private val timetableBg = dayNight(Color(0xFFFFFFFF), Color(0xFF161E26))
    private val timetableBorder = dayNight(Color(0xFFE2E8F0), Color(0xFF2D3748))
    private val primaryText = dayNight(Color(0xFF1A202C), Color(0xFFF7FAFC))
    private val secondaryText = dayNight(Color(0xFF4A5568), Color(0xFFA0AEC0))
    private val highlightText = dayNight(Color(0xFF0D3B66), Color(0xFF63B3ED))
    private val passedCheckColor = dayNight(Color(0xFF0D3B66), Color(0xFF63B3ED))
    private val currentRowBg = dayNight(Color(0xFFD6E9FA), Color(0xFF1E4A73))
    private val currentText = dayNight(Color(0xFF0A2540), Color(0xFFFFFFFF))

    private fun dayNight(day: Color, night: Color): ColorProvider = DayNightColorProvider(day, night)

    /** Text size and weight chosen in Settings, plus the device font scale. */
    internal class Typo(snapshot: PrayerWidgetSnapshot, fontScale: Float) {
        val scale = snapshot.fontSize.scale
        val bold = snapshot.boldText
        val weight = if (bold) FontWeight.Bold else FontWeight.Normal
        private val dpPerSp = scale * fontScale

        fun sp(base: Float) = (base * scale).sp

        /** Rough on-screen height in dp of one line of text of [base] sp. */
        fun lineDp(base: Float): Float = base * dpPerSp * LINE_HEIGHT
    }

    internal enum class Layout { LIST, TWO_COLUMNS, WINDOW, COMPACT }

    private const val LINE_HEIGHT = 1.4f
    private const val ROW_TEXT_SP = 12f
    private const val ROW_PADDING_DP = 6f
    private const val HEADER_TEXT_SP = 13f
    private const val HEADER_PADDING_DP = 20f
    private const val FOOTER_TEXT_SP = 11f
    private const val FOOTER_PADDING_DP = 9f
    private const val TWO_COLUMN_MIN_WIDTH_DP = 230f
    private const val MIN_WINDOW_ROWS = 3

    private fun rowDp(t: Typo) = t.lineDp(ROW_TEXT_SP) + ROW_PADDING_DP
    private fun headerDp(t: Typo) = t.lineDp(HEADER_TEXT_SP) + HEADER_PADDING_DP
    private fun footerDp(t: Typo) = t.lineDp(FOOTER_TEXT_SP) + FOOTER_PADDING_DP

    /**
     * Picks the richest layout that fits the real widget size without the
     * launcher clipping rows: one list, two columns of four, a window of rows
     * around the current prayer, or the compact countdown.
     */
    internal fun chooseLayout(width: Float, height: Float, rows: Int, t: Typo): Layout {
        val body = height - headerDp(t) - 4f
        val withFooter = body - footerDp(t)
        return when {
            withFooter >= rows * rowDp(t) -> Layout.LIST
            width >= TWO_COLUMN_MIN_WIDTH_DP && body >= ((rows + 1) / 2) * rowDp(t) -> Layout.TWO_COLUMNS
            body >= MIN_WINDOW_ROWS * rowDp(t) -> Layout.WINDOW
            else -> Layout.COMPACT
        }
    }

    @Composable
    fun Content(snapshot: PrayerWidgetSnapshot) {
        val size = LocalSize.current
        val context = LocalContext.current
        val typo = Typo(snapshot, context.resources.configuration.fontScale)
        val description = if (snapshot.availability == PrayerWidgetAvailability.AVAILABLE) {
            context.getString(
                R.string.widget_content_description,
                snapshot.locationName ?: context.getString(R.string.location_unavailable),
                prayerLabel(context, snapshot.nextPrayer),
                formatTarget(context, snapshot.nextTargetEpochMillis, snapshot.timeZoneId),
            )
        } else {
            context.getString(R.string.prayer_data_unavailable)
        }
        val rootModifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(timetableBg)
            .cornerRadius(16.dp)
            .semantics { contentDescription = description }
            .clickable(actionStartActivity<MainActivity>())

        Box(
            modifier = rootModifier,
            contentAlignment = Alignment.Center,
        ) {
            if (snapshot.availability == PrayerWidgetAvailability.AVAILABLE) {
                val items = snapshot.timetableItems
                when (chooseLayout(size.width.value, size.height.value, items.size, typo)) {
                    Layout.LIST -> TimetableContent(snapshot, typo, showFooter = true) {
                        TimetableColumn(items, snapshot.timeZoneId, typo, GlanceModifier.fillMaxWidth())
                    }
                    Layout.TWO_COLUMNS -> {
                        val body = size.height.value - headerDp(typo) - 4f
                        val half = (items.size + 1) / 2
                        val footer = body - footerDp(typo) >= half * rowDp(typo)
                        TimetableContent(snapshot, typo, showFooter = footer) {
                            Row(modifier = GlanceModifier.fillMaxWidth()) {
                                TimetableColumn(items.take(half), snapshot.timeZoneId, typo, GlanceModifier.defaultWeight())
                                Spacer(modifier = GlanceModifier.width(12.dp))
                                TimetableColumn(items.drop(half), snapshot.timeZoneId, typo, GlanceModifier.defaultWeight())
                            }
                        }
                    }
                    Layout.WINDOW -> {
                        val body = size.height.value - headerDp(typo) - 4f
                        val footer = body - footerDp(typo) >= MIN_WINDOW_ROWS * rowDp(typo)
                        val available = if (footer) body - footerDp(typo) else body
                        val count = (available / rowDp(typo)).toInt().coerceIn(1, items.size)
                        val anchor = items.indexOfFirst { it.isCurrent }
                            .takeIf { it >= 0 }
                            ?: items.indexOfFirst { it.isNext }.coerceAtLeast(0)
                        val first = (anchor - 1).coerceIn(0, items.size - count)
                        TimetableContent(snapshot, typo, showFooter = footer) {
                            TimetableColumn(
                                items.subList(first, first + count),
                                snapshot.timeZoneId,
                                typo,
                                GlanceModifier.fillMaxWidth(),
                            )
                        }
                    }
                    Layout.COMPACT -> CompactContent(snapshot, typo)
                }
            } else {
                UnavailableContent()
            }
        }
    }

    @Composable
    private fun TimetableContent(
        snapshot: PrayerWidgetSnapshot,
        typo: Typo,
        showFooter: Boolean,
        body: @Composable () -> Unit,
    ) {
        val context = LocalContext.current
        val nextName = prayerLabel(context, snapshot.nextPrayer)

        Column(modifier = GlanceModifier.fillMaxSize()) {
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(navyHeader)
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                verticalAlignment = Alignment.Vertical.CenterVertically,
            ) {
                Text(
                    text = formatNextPrayer(context, nextName, snapshot.nextTargetEpochMillis),
                    modifier = GlanceModifier.defaultWeight(),
                    style = TextStyle(
                        color = ColorProvider(Color.White),
                        fontSize = typo.sp(HEADER_TEXT_SP),
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    ),
                    maxLines = 1,
                )
                Text(
                    text = "⚙",
                    modifier = GlanceModifier
                        .padding(8.dp)
                        .semantics {
                            contentDescription = context.getString(R.string.widget_open_settings)
                        }
                        .clickable(actionStartActivityIntent(PrayerWidgetRoute.settingsIntent(context))),
                    style = TextStyle(
                        color = ColorProvider(Color.White),
                        fontSize = 14.sp,
                    ),
                )
            }

            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .defaultWeight()
                    .padding(horizontal = 10.dp, vertical = 2.dp),
                verticalAlignment = Alignment.Vertical.CenterVertically,
            ) {
                body()
            }

            if (showFooter) {
                Box(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(timetableBorder)
                ) {}

                val hijriText = snapshot.hijriDate?.let { "${String.format(Locale.ROOT, "%02d", it.day)} ${it.monthName} ${it.year} H" }
                    ?: context.getString(R.string.hijri_unavailable)
                Box(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = hijriText,
                        style = TextStyle(
                            color = secondaryText,
                            fontSize = typo.sp(FOOTER_TEXT_SP),
                            fontWeight = if (typo.bold) FontWeight.Bold else FontWeight.Medium,
                            textAlign = TextAlign.Center,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }

    @Composable
    private fun TimetableColumn(
        items: List<PrayerTimetableItem>,
        timeZoneId: String?,
        typo: Typo,
        modifier: GlanceModifier,
    ) {
        Column(modifier = modifier) {
            items.forEach { item -> TimetableRow(item, timeZoneId, typo) }
        }
    }

    @Composable
    private fun TimetableRow(item: PrayerTimetableItem, timeZoneId: String?, typo: Typo) {
        val context = LocalContext.current
        val checkIcon = when {
            item.isCurrent -> "●"
            item.isPassed -> "✓"
            else -> "○"
        }
        val highlighted = item.isCurrent || item.isNext
        val rowColor = when {
            item.isCurrent -> currentText
            item.isNext -> highlightText
            else -> primaryText
        }
        val fontWeight = if (highlighted) FontWeight.Bold else typo.weight
        val iconColor = when {
            item.isCurrent -> currentText
            item.isPassed -> passedCheckColor
            highlighted -> highlightText
            else -> secondaryText
        }
        val rowModifier = GlanceModifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .let { if (item.isCurrent) it.background(currentRowBg).cornerRadius(8.dp) else it }

        Row(
            modifier = rowModifier,
            verticalAlignment = Alignment.Vertical.CenterVertically,
        ) {
            Text(
                text = checkIcon,
                style = TextStyle(
                    color = iconColor,
                    fontSize = typo.sp(ROW_TEXT_SP),
                    fontWeight = FontWeight.Bold,
                ),
            )
            Spacer(modifier = GlanceModifier.width(6.dp))
            Text(
                text = timetableEntryLabel(context, item.entry),
                modifier = GlanceModifier.defaultWeight(),
                style = TextStyle(
                    color = rowColor,
                    fontSize = typo.sp(ROW_TEXT_SP),
                    fontWeight = fontWeight,
                ),
                maxLines = 1,
            )
            Text(
                text = formatTarget(context, item.timeEpochMillis, timeZoneId),
                style = TextStyle(
                    color = rowColor,
                    fontSize = typo.sp(ROW_TEXT_SP),
                    fontWeight = fontWeight,
                ),
                maxLines = 1,
            )
        }
    }

    private fun timetableEntryLabel(context: Context, entry: PrayerWidgetTimetableEntry): String = when (entry) {
        PrayerWidgetTimetableEntry.IMSAK -> context.getString(R.string.prayer_imsak)
        PrayerWidgetTimetableEntry.FAJR -> context.getString(R.string.prayer_fajr)
        PrayerWidgetTimetableEntry.SUNRISE -> context.getString(R.string.prayer_sunrise)
        PrayerWidgetTimetableEntry.DHUHA -> context.getString(R.string.prayer_dhuha)
        PrayerWidgetTimetableEntry.DHUHR -> context.getString(R.string.prayer_dhuhr)
        PrayerWidgetTimetableEntry.ASR -> context.getString(R.string.prayer_asr)
        PrayerWidgetTimetableEntry.MAGHRIB -> context.getString(R.string.prayer_maghrib)
        PrayerWidgetTimetableEntry.ISHA -> context.getString(R.string.prayer_isha)
    }

    @Composable
    private fun CompactContent(snapshot: PrayerWidgetSnapshot, typo: Typo) {
        val context = LocalContext.current
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .padding(10.dp),
            horizontalAlignment = Alignment.Horizontal.CenterHorizontally,
            verticalAlignment = Alignment.Vertical.CenterVertically,
        ) {
            Text(
                text = snapshot.locationName.orEmpty(),
                style = TextStyle(
                    color = secondaryText,
                    fontSize = typo.sp(11f),
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                ),
                maxLines = 1,
            )
            Spacer(modifier = GlanceModifier.height(2.dp))
            Text(
                text = prayerLabel(context, snapshot.nextPrayer),
                style = TextStyle(
                    color = highlightText,
                    fontSize = typo.sp(16f),
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                ),
                maxLines = 1,
            )
            Text(
                text = formatTarget(context, snapshot.nextTargetEpochMillis, snapshot.timeZoneId),
                style = TextStyle(
                    color = primaryText,
                    fontSize = typo.sp(13f),
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                ),
            )
            Spacer(modifier = GlanceModifier.height(4.dp))
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                horizontalAlignment = Alignment.Horizontal.CenterHorizontally,
            ) {
                Countdown(snapshot.nextTargetEpochMillis, typo)
            }
        }
    }

    @Composable
    private fun UnavailableContent() {
        val context = LocalContext.current
        Column(
            modifier = GlanceModifier.fillMaxWidth().padding(12.dp),
            horizontalAlignment = Alignment.Horizontal.CenterHorizontally,
        ) {
            Text(
                text = context.getString(R.string.prayer_data_unavailable),
                style = TextStyle(color = primaryText, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
            Spacer(modifier = GlanceModifier.height(4.dp))
            Text(
                text = context.getString(R.string.prayer_data_unavailable_detail),
                style = TextStyle(color = secondaryText, fontSize = 10.sp),
                maxLines = 2,
            )
        }
    }

    @Composable
    private fun Countdown(targetEpochMillis: Long?, typo: Typo) {
        if (targetEpochMillis == null) return
        val remainingMillis = targetEpochMillis - System.currentTimeMillis()
        if (remainingMillis <= 0) return

        val context = LocalContext.current
        val remoteViews = RemoteViews(context.packageName, R.layout.widget_chronometer).apply {
            setChronometer(
                R.id.chronometer,
                SystemClock.elapsedRealtime() + remainingMillis,
                "%s",
                true,
            )
            // Count down to the next prayer instead of showing "-8:52:01".
            setChronometerCountDown(R.id.chronometer, true)
            setTextViewTextSize(R.id.chronometer, TypedValue.COMPLEX_UNIT_SP, 20f * typo.scale)
            setTextColor(R.id.chronometer, countdownTextColor(context))
            setContentDescription(R.id.chronometer, context.getString(R.string.widget_countdown_description))
        }
        AndroidRemoteViews(remoteViews = remoteViews)
    }

    private fun prayerLabel(context: Context, prayer: Prayer?): String = when (prayer) {
        Prayer.IMSAK -> context.getString(R.string.prayer_imsak)
        Prayer.FAJR -> context.getString(R.string.prayer_fajr)
        Prayer.SUNRISE -> context.getString(R.string.prayer_sunrise)
        Prayer.DHUHA -> context.getString(R.string.prayer_dhuha)
        Prayer.DHUHR -> context.getString(R.string.prayer_dhuhr)
        Prayer.ASR -> context.getString(R.string.prayer_asr)
        Prayer.MAGHRIB -> context.getString(R.string.prayer_maghrib)
        Prayer.ISHA -> context.getString(R.string.prayer_isha)
        Prayer.MIDNIGHT -> context.getString(R.string.prayer_midnight)
        Prayer.TAHAJJUD -> context.getString(R.string.prayer_tahajjud)
        null -> context.getString(R.string.value_unavailable)
    }

    private fun formatTarget(context: Context, epochMillis: Long?, timeZoneId: String?): String {
        if (epochMillis == null || timeZoneId == null) return context.getString(R.string.value_unavailable)
        val timeZone = runCatching { TimeZone.of(timeZoneId) }.getOrNull()
            ?: return context.getString(R.string.value_unavailable)
        val local = Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(timeZone)
        return String.format(Locale.ROOT, "%02d:%02d", local.hour, local.minute)
    }

    private fun formatNextPrayer(context: Context, prayerName: String, targetEpochMillis: Long?): String {
        if (targetEpochMillis == null) return prayerName
        val diffMillis = targetEpochMillis - System.currentTimeMillis()
        if (diffMillis <= 0) return prayerName
        val totalMinutes = diffMillis / (1000 * 60)
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return when {
            hours > 0 -> context.getString(
                R.string.widget_next_prayer_hours,
                prayerName,
                hours.toInt(),
            )
            else -> context.getString(
                R.string.widget_next_prayer_minutes,
                prayerName,
                minutes.toInt(),
            )
        }
    }

    private fun countdownTextColor(context: Context): Int {
        val isNight = context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        return if (isNight) 0xFF63B3ED.toInt() else 0xFF0D3B66.toInt()
    }
}
