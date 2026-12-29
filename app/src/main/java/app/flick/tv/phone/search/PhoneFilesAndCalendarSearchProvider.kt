// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.phone.search

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import android.provider.MediaStore
import android.text.format.DateFormat
import de.faserf.search.CusmSearchScorer
import de.faserf.search.ParsedSearchQuery
import de.faserf.search.SearchResultKind
import de.faserf.search.SearchScope
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Date

/**
 * Local Device Files (MediaStore Downloads/Documents) & upcoming Calendar Events search provider.
 * Gracefully returns emptyList() when runtime permissions are not granted.
 */
class PhoneFilesAndCalendarSearchProvider(
    private val context: Context,
    private val german: Boolean = true,
) : UniversalSearchProvider {
    override val id: String = "phone_files_and_calendar"
    override val scope: SearchScope = SearchScope.FILES
    override val isAsync: Boolean = false

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> = withContext(Dispatchers.IO) {
        val q = query.cleanQuery.trim()
        if (q.length < 3 && !query.isExplicitCommand) return@withContext emptyList()
        val files = searchMediaStoreFiles(q)
        val events = if (query.scope == SearchScope.ALL || query.scope == SearchScope.PEOPLE) searchCalendarEvents(q) else emptyList()
        files + events
    }

    private fun searchMediaStoreFiles(query: String): List<UniversalSearchItem> = runCatching {
        val uri: Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Files.getContentUri("external")
        }
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.SIZE,
        )
        val selection = "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("%$query%")
        val out = mutableListOf<UniversalSearchItem>()
        context.contentResolver.query(uri, projection, selection, args, "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC")?.use { c ->
            val idIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val nameIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val mimeIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
            val sizeIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
            while (c.moveToNext() && out.size < 8) {
                val id = c.getLong(idIdx)
                val name = c.getString(nameIdx)?.takeIf { it.isNotBlank() } ?: continue
                val mime = c.getString(mimeIdx) ?: "*/*"
                val sizeKb = (c.getLong(sizeIdx) / 1024L).coerceAtLeast(0L)
                val score = CusmSearchScorer.scoreNormalized(query, name, mime)
                if (score <= 0.0 && query.isNotBlank()) continue
                val contentUri = ContentUris.withAppendedId(uri, id)
                out += UniversalSearchItem(
                    id = "file:$id",
                    kind = SearchResultKind.LOCAL_FILE,
                    scope = SearchScope.FILES,
                    title = name,
                    subtitle = "$sizeKb KB · ${mime.substringAfter('/')}",
                    badge = if (german) "Datei" else "File",
                    iconKey = if (mime.contains("pdf")) "pdf" else "document",
                    baseScore = maxOf(55.0, score * 0.85),
                    onPrimaryAction = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW)
                                    .setDataAndType(contentUri, mime)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
                            )
                        }
                    },
                )
            }
        }
        out
    }.getOrDefault(emptyList())

    private fun searchCalendarEvents(query: String): List<UniversalSearchItem> = runCatching {
        val now = System.currentTimeMillis()
        val end = now + 14L * 86_400_000L
        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.EVENT_LOCATION,
        )
        val selection = "${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} <= ? AND ${CalendarContract.Events.TITLE} LIKE ?"
        val args = arrayOf(now.toString(), end.toString(), "%$query%")
        val out = mutableListOf<UniversalSearchItem>()
        context.contentResolver.query(CalendarContract.Events.CONTENT_URI, projection, selection, args, "${CalendarContract.Events.DTSTART} ASC")?.use { c ->
            val idIdx = c.getColumnIndexOrThrow(CalendarContract.Events._ID)
            val titleIdx = c.getColumnIndexOrThrow(CalendarContract.Events.TITLE)
            val startIdx = c.getColumnIndexOrThrow(CalendarContract.Events.DTSTART)
            val locIdx = c.getColumnIndexOrThrow(CalendarContract.Events.EVENT_LOCATION)
            while (c.moveToNext() && out.size < 5) {
                val id = c.getLong(idIdx)
                val title = c.getString(titleIdx)?.takeIf { it.isNotBlank() } ?: continue
                val startMs = c.getLong(startIdx)
                val loc = c.getString(locIdx).orEmpty()
                val whenStr = DateFormat.format("EEE dd.MM. HH:mm", Date(startMs)).toString()
                val sub = if (loc.isNotBlank()) "$whenStr · $loc" else whenStr
                val score = CusmSearchScorer.scoreNormalized(query, title, sub)
                out += UniversalSearchItem(
                    id = "cal:$id",
                    kind = SearchResultKind.CALENDAR_EVENT,
                    scope = SearchScope.FILES,
                    title = title,
                    subtitle = sub,
                    badge = if (german) "Termin" else "Event",
                    iconKey = "calendar",
                    baseScore = maxOf(62.0, score * 0.9),
                    onPrimaryAction = {
                        runCatching {
                            val eventUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)
                            context.startActivity(Intent(Intent.ACTION_VIEW, eventUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    },
                )
            }
        }
        out
    }.getOrDefault(emptyList())
}
