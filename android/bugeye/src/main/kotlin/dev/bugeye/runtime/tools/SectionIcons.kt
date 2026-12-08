package dev.bugeye.runtime.tools

import dev.bugeye.BugeyeIcon
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.ToneKind

internal fun BugeyeIcon.symbol(): Symbol = when (this) {
    BugeyeIcon.Person -> Symbol.Person
    BugeyeIcon.Lock -> Symbol.Lock
    BugeyeIcon.CreditCard -> Symbol.CreditCard
    BugeyeIcon.Cart -> Symbol.ShoppingCart
    BugeyeIcon.Bell -> Symbol.Notifications
    BugeyeIcon.Flask -> Symbol.Science
    BugeyeIcon.Settings -> Symbol.Settings
    BugeyeIcon.Bug -> Symbol.BugReport
    BugeyeIcon.Location -> Symbol.LocationOn
    BugeyeIcon.Globe -> Symbol.Public
    BugeyeIcon.Calendar -> Symbol.CalendarToday
    BugeyeIcon.Clock -> Symbol.Schedule
    BugeyeIcon.Database -> Symbol.Database
    BugeyeIcon.Cloud -> Symbol.Cloud
    BugeyeIcon.Chat -> Symbol.ChatBubble
    BugeyeIcon.Mail -> Symbol.Mail
    BugeyeIcon.Star -> Symbol.Star
    BugeyeIcon.Home -> Symbol.Home
    BugeyeIcon.Wrench -> Symbol.Build
    BugeyeIcon.Bolt -> Symbol.Bolt
    BugeyeIcon.Image -> Symbol.Image
    BugeyeIcon.Play -> Symbol.PlayArrow
    BugeyeIcon.Document -> Symbol.Description
    BugeyeIcon.Chart -> Symbol.BarChart
}

private val SECTION_TONES = listOf(ToneKind.Violet, ToneKind.Amber, ToneKind.Blue, ToneKind.Green, ToneKind.Accent)

/** Boxes take their tint by position, so neighbours never match. */
internal fun sectionTone(index: Int): ToneKind = SECTION_TONES[index % SECTION_TONES.size]

/** The title's first character, uppercased, for a section without an icon. */
internal fun sectionLetter(title: String): String {
    val trimmed = title.trim()
    if (trimmed.isEmpty()) return "?"
    return String(Character.toChars(trimmed.codePointAt(0))).uppercase()
}
