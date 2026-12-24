package com.proshottimer.data.export

import android.content.Context
import android.net.Uri
import android.util.Log
import com.proshottimer.data.repo.TrainingRepository
import com.proshottimer.domain.export.ShotCsv
import java.io.IOException
import java.text.DecimalFormatSymbols
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Writes every saved series to a file the shooter has chosen. */
class HistoryExport(private val context: Context, private val training: TrainingRepository) {

    /** @return false when the file could not be written in full. */
    suspend fun save(to: Uri, locale: Locale): Boolean = withContext(Dispatchers.IO) {
        val series = training.exportSeries()
        try {
            // "wt": replacing a longer file must not leave its end behind.
            val out = context.contentResolver.openOutputStream(to, "wt") ?: return@withContext false
            out.bufferedWriter().use { ShotCsv.write(series, separatorFor(locale), ZoneId.systemDefault(), it) }
            true
        } catch (e: IOException) {
            Log.w("HistoryExport", "Could not write the file", e)
            false
        } catch (e: SecurityException) {
            Log.w("HistoryExport", "Not allowed to write the file", e)
            false
        }
    }

    companion object {
        /** Spreadsheets split on ';' wherever the comma is already the decimal separator. */
        fun separatorFor(locale: Locale): Char =
            if (DecimalFormatSymbols.getInstance(locale).decimalSeparator == ',') ';' else ','
    }
}
