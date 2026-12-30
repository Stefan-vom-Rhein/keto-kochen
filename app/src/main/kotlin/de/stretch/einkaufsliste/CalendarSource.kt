package de.stretch.einkaufsliste

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import java.io.IOException
import java.time.LocalDate
import java.util.TimeZone

/** [local]: gehört zu keinem Konto und liegt nur auf diesem Gerät. */
data class DeviceCalendar(val id: Long, val name: String, val account: String, val synced: Boolean = true, val local: Boolean = false)

/** [repeats]: ein Termin aus einer Serie; alle haben dieselbe [id]. */
data class CalendarEvent(val id: Long, val begin: Long, val allDay: Boolean, val title: String, val description: String, val repeats: Boolean = false) {
    val key get() = "$id@$begin"

    companion object {
        /** Der Teil des Schlüssels, der beim Verschieben gleich bleibt */
        fun id(key: String) = key.substringBefore('@')
    }
}

/** Liest die auf dem Gerät synchronisierten Kalender. */
class CalendarSource(private val context: Context) {
    fun calendars(): List<DeviceCalendar> = buildList {
        val columns = arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.SYNC_EVENTS, Calendars.ACCOUNT_TYPE)
        context.contentResolver.query(Calendars.CONTENT_URI, columns, null, null, Calendars.CALENDAR_DISPLAY_NAME)?.use { c ->
            while (c.moveToNext()) add(DeviceCalendar(c.getLong(0), c.getString(1).orEmpty(), c.getString(2).orEmpty(), c.getInt(3) != 0, c.getString(4) == CalendarContract.ACCOUNT_TYPE_LOCAL))
        }
    }

    /** Legt einen Kalender an, der ohne Konto auskommt. Nur wer sich als Abgleichsdienst ausgibt, darf das. */
    fun create(name: String) {
        val uri = Calendars.CONTENT_URI.buildUpon().appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(Calendars.ACCOUNT_NAME, name).appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL).build()
        context.contentResolver.insert(uri, ContentValues().apply {
            put(Calendars.ACCOUNT_NAME, name)
            put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(Calendars.OWNER_ACCOUNT, name)
            put(Calendars.NAME, name)
            put(Calendars.CALENDAR_DISPLAY_NAME, name)
            put(Calendars.CALENDAR_COLOR, 0xFF2E6B3A.toInt())
            put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
            put(Calendars.CALENDAR_TIME_ZONE, TimeZone.getDefault().id)
            put(Calendars.SYNC_EVENTS, 1)
            put(Calendars.VISIBLE, 1)
        }) ?: throw IOException("Der Kalender ließ sich nicht anlegen.")
    }

    /** Freigegebene Kalender sind manchmal nur zum Lesen. */
    fun canWrite(calendar: Long): Boolean = context.contentResolver.query(ContentUris.withAppendedId(Calendars.CONTENT_URI, calendar), arrayOf(Calendars.CALENDAR_ACCESS_LEVEL), null, null, null)
        ?.use { it.moveToFirst() && it.getInt(0) >= Calendars.CAL_ACCESS_CONTRIBUTOR } == true

    /** Ganztägige Termine liegen in Android auf Mitternacht UTC. */
    private fun values(date: LocalDate, title: String, description: String) = ContentValues().apply {
        put(Events.TITLE, title)
        put(Events.DESCRIPTION, description)
        put(Events.DTSTART, date.toEpochDay() * DAY)
        put(Events.DTEND, (date.toEpochDay() + 1) * DAY)
        put(Events.ALL_DAY, 1)
        put(Events.EVENT_TIMEZONE, "UTC")
    }

    /** Trägt einen ganztägigen Termin ein und nennt seine Kennung. */
    fun add(calendar: Long, date: LocalDate, title: String, description: String = ""): Long {
        val new = values(date, title, description).apply { put(Events.CALENDAR_ID, calendar); put(Events.AVAILABILITY, Events.AVAILABILITY_FREE) }
        return context.contentResolver.insert(Events.CONTENT_URI, new)?.lastPathSegment?.toLongOrNull() ?: throw IOException("Der Termin „$title“ ließ sich nicht eintragen.")
    }

    fun change(id: Long, date: LocalDate, title: String, description: String = "") {
        if (context.contentResolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, id), values(date, title, description), null, null) == 0) throw IOException("Der Termin „$title“ ließ sich nicht ändern.")
    }

    fun delete(id: Long) { context.contentResolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, id), null, null) }

    /** Bittet Android, die Kalender jetzt mit dem Server abzugleichen; ob und wann, entscheidet das System. */
    fun requestSync() = ContentResolver.requestSync(null, CalendarContract.AUTHORITY, Bundle().apply {
        putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
        putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
    })

    fun events(calendar: Long, from: Long, to: Long): List<CalendarEvent> {
        // Ganztägige Termine liegen auf Mitternacht UTC: einen Tag früher suchen und danach genau filtern.
        val uri = Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, from - DAY); ContentUris.appendId(it, to + DAY) }.build()
        val columns = arrayOf(Instances.EVENT_ID, Instances.BEGIN, Instances.ALL_DAY, Instances.TITLE, Instances.DESCRIPTION, Instances.RRULE, Instances.RDATE)
        val where = "${Instances.CALENDAR_ID} = $calendar"
        return buildList {
            context.contentResolver.query(uri, columns, where, null, "${Instances.BEGIN} ASC")?.use { c ->
                while (c.moveToNext()) {
                    val allDay = c.getInt(2) == 1
                    val raw = c.getLong(1)
                    val begin = if (allDay) raw - TimeZone.getDefault().getOffset(raw) else raw
                    if (begin in from until to) add(CalendarEvent(c.getLong(0), begin, allDay, c.getString(3).orEmpty(), c.getString(4).orEmpty(), !c.getString(5).isNullOrEmpty() || !c.getString(6).isNullOrEmpty()))
                }
            }
        }.distinctBy { it.key }.sortedBy { it.begin }
    }

    private companion object { const val DAY = 86_400_000L }
}
