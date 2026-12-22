package dev.pausa.mop.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")
private val DAY_FMT = DateTimeFormatter.ofPattern("d MMM")

/** "HH:mm" — used inside chat bubbles. */
fun fmtTime(epochMs: Long): String =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(TIME_FMT)

/** "HH:mm" if today, else "d MMM" — used in the conversation list. */
fun fmtListTime(epochMs: Long): String {
    val zoned = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
    return if (zoned.toLocalDate() == LocalDate.now()) TIME_FMT.format(zoned) else DAY_FMT.format(zoned)
}
