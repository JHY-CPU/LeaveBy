package com.aidaily.app.ui.components

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import java.time.LocalDate
import java.time.LocalTime

fun showDatePicker(
    context: Context,
    initial: LocalDate?,
    onPicked: (LocalDate) -> Unit,
) {
    val base = initial ?: LocalDate.now()
    DatePickerDialog(
        context,
        { _, year, month, day -> onPicked(LocalDate.of(year, month + 1, day)) },
        base.year,
        base.monthValue - 1,
        base.dayOfMonth,
    ).show()
}

fun showTimePicker(
    context: Context,
    initial: LocalTime?,
    onPicked: (LocalTime) -> Unit,
) {
    val base = initial ?: LocalTime.of(9, 0)
    TimePickerDialog(
        context,
        { _, hour, minute -> onPicked(LocalTime.of(hour, minute)) },
        base.hour,
        base.minute,
        true,
    ).show()
}
