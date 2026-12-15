package com.aidaily.app.ui

import com.aidaily.core.model.Candidate
import com.aidaily.core.model.DeadlinePrecision
import com.aidaily.core.model.Task
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private val HHMM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

fun LocalDateTime.hhmm(): String = format(HHMM)

fun LocalTime.hhmm(): String = format(HHMM)

fun LocalDateTime.monthDay(): String = "${monthValue}月${dayOfMonth}日"

fun LocalDateTime.monthDayTime(): String = "${monthValue}月${dayOfMonth}日 ${hhmm()}"

/** 用户只补了消息日期、没有具体时刻时（存为 00:00），展示上不要假装知道 00:00。 */
fun LocalDateTime.dateOnlyIfMidnight(): String =
    if (hour == 0 && minute == 0) monthDay() else monthDayTime()

fun LocalDate.monthDay(): String = "${monthValue}月${dayOfMonth}日"

fun LocalDateTime.weekdayCn(): String = toLocalDate().weekdayCn()

fun LocalDate.weekdayCn(): String = when (dayOfWeek.value) {
    1 -> "周一"
    2 -> "周二"
    3 -> "周三"
    4 -> "周四"
    5 -> "周五"
    6 -> "周六"
    else -> "周日"
}

fun LocalDate.dateHeading(): String = "${monthValue}月${dayOfMonth}日 · ${weekdayCn()}"

fun LocalDateTime.dateHeading(): String = "${monthValue}月${dayOfMonth}日 · ${weekdayCn()}"

fun LocalDate.shortDate(): String = "${monthValue}/${dayOfMonth} ${weekdayCn()}"

fun greeting(now: LocalDateTime): String = when (now.hour) {
    in 5..8 -> "早上好"
    in 9..11 -> "上午好"
    in 12..13 -> "中午好"
    in 14..17 -> "下午好"
    in 18..22 -> "晚上好"
    else -> "夜深了"
}

fun Task.deadlineLabel(): String {
    val d = deadline ?: return "未设截止"
    val base = "${d.monthValue}月${d.dayOfMonth}日 ${d.weekdayCn()} ${d.hhmm()}"
    return when (deadlinePrecision) {
        DeadlinePrecision.DATE -> "${d.monthValue}月${d.dayOfMonth}日 ${d.weekdayCn()}前 · 仅日期"
        DeadlinePrecision.DATE_TIME -> "$base 前"
        DeadlinePrecision.NONE -> "未设截止"
    }
}

fun Candidate.deadlineLabel(): String {
    val d = deadline ?: return deadlineText?.takeIf { it.isNotBlank() }?.let { "$it · 日期待定" } ?: "到期日待定"
    return when (deadlinePrecision) {
        DeadlinePrecision.DATE -> "${d.monthValue}月${d.dayOfMonth}日 ${d.weekdayCn()}前 · 仅日期"
        DeadlinePrecision.DATE_TIME -> "${d.monthValue}月${d.dayOfMonth}日 ${d.weekdayCn()} ${d.hhmm()} 前"
        DeadlinePrecision.NONE -> deadlineText ?: "到期日待定"
    }
}

fun Task.windowLabel(): String? {
    val s = windowStart
    val e = windowEnd
    return when {
        s != null && e != null -> "${s.monthValue}月${s.dayOfMonth}日 ${s.hhmm()}–${e.hhmm()}"
        e != null -> "${e.monthValue}月${e.dayOfMonth}日 ${e.hhmm()} 关闭"
        else -> null
    }
}

fun Task.durationLabel(): String {
    val walk = walkMinutes
    val handle = handlingMinutes
    return when {
        walk == null && handle == null -> "用时待补"
        walk == null -> "路程待补 · 排队 ${queueMinutes}′ · 办理 ${handle}′"
        handle == null -> "步行 ${walk}′ · 排队 ${queueMinutes}′ · 办理待补"
        else -> "步行 ${walk}′ · 排队 ${queueMinutes}′ · 办理 ${handle}′"
    }
}

fun Task.materialsLabel(): String = materials.joinToString("、") { it.name }

fun minutesLabel(total: Int): String {
    val h = total / 60
    val m = total % 60
    return when {
        h > 0 && m > 0 -> "${h} 小时 ${m} 分钟"
        h > 0 -> "${h} 小时"
        else -> "${m} 分钟"
    }
}

fun taskStatusLabel(status: com.aidaily.core.model.TaskStatus): String = when (status) {
    com.aidaily.core.model.TaskStatus.TODO -> "待办"
    com.aidaily.core.model.TaskStatus.WAITING -> "等待中"
    com.aidaily.core.model.TaskStatus.DONE -> "已完成"
    com.aidaily.core.model.TaskStatus.CANCELLED -> "已结束"
}

fun sourceKindLabel(kind: com.aidaily.core.model.SourceKind?): String = when (kind) {
    com.aidaily.core.model.SourceKind.SHARED_TEXT -> "分享的文字"
    com.aidaily.core.model.SourceKind.SCREENSHOT -> "相册截图"
    com.aidaily.core.model.SourceKind.DEMO -> "演示数据"
    null -> "自己记的"
}
