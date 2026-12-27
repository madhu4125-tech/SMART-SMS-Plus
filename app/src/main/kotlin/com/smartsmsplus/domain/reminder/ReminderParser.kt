package com.smartsmsplus.domain.reminder

import com.smartsmsplus.domain.model.DisplayFormatters
import com.smartsmsplus.domain.model.ParsedReminderDraft
import com.smartsmsplus.domain.model.ReminderParseResult
import com.smartsmsplus.domain.model.ReminderType
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId
import java.util.Locale

/**
 * Clean-room local parser that extracts Movie, Train, Bus, Flight, and Bill reminders
 * (and PNR/booking cancellations) from Indian SMS formats with zero network access.
 */
class ReminderParser {

    fun parse(
        rawAddress: String,
        body: String,
        receivedAtMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): ReminderParseResult {
        val cleanedBody = body.replace(Regex("\\s+"), " ").trim()
        if (cleanedBody.length < 12) return ReminderParseResult.None

        val sender = DisplayFormatters.cleanSenderDisplay(rawAddress).uppercase(Locale.ROOT)
        val combinedUpper = "$sender $cleanedBody".uppercase(Locale.ROOT)

        // 1. Detect cancellations/refunds before bookings so follow-up SMS can dismiss old reminders.
        if (cancellationRegex.containsMatchIn(cleanedBody)) {
            val typeHint = detectTypeHint(sender, cleanedBody)
            val refId = extractReferenceId(cleanedBody, typeHint)
            if (refId != null || typeHint != null) {
                return ReminderParseResult.Cancellation(
                    referenceId = refId,
                    typeHint = typeHint
                )
            }
        }

        // 2. Skip pure promotional offers and already-paid bill confirmations.
        if (looksPromotional(cleanedBody)) return ReminderParseResult.None
        if (billPaidConfirmRegex.containsMatchIn(cleanedBody) && !bookingConfirmRegex.containsMatchIn(cleanedBody)) {
            return ReminderParseResult.None
        }

        val referenceDate = Instant.ofEpochMilli(receivedAtMillis).atZone(zoneId).toLocalDate()
        val type = classifyReminderType(sender, cleanedBody, combinedUpper) ?: return ReminderParseResult.None

        // Require stronger confirmation context for OTP-like messages.
        if (otpLikeRegex.containsMatchIn(cleanedBody) && !bookingConfirmRegex.containsMatchIn(cleanedBody)) {
            return ReminderParseResult.None
        }

        val parsedDateTime = extractEventDateTime(cleanedBody, type, referenceDate, zoneId)
            ?: return ReminderParseResult.None

        val draft = when (type) {
            ReminderType.TRAIN -> buildTrainDraft(cleanedBody, parsedDateTime)
            ReminderType.FLIGHT -> buildFlightDraft(sender, cleanedBody, parsedDateTime)
            ReminderType.BUS -> buildBusDraft(sender, cleanedBody, parsedDateTime)
            ReminderType.MOVIE -> buildMovieDraft(sender, cleanedBody, parsedDateTime)
            ReminderType.BILL -> buildBillDraft(sender, cleanedBody, parsedDateTime)
        }
        return ReminderParseResult.Booking(draft)
    }

    /**
     * Suggests a best-effort reminder type when a user manually long-presses an SMS.
     */
    fun suggestType(rawAddress: String, body: String): ReminderType {
        val sender = DisplayFormatters.cleanSenderDisplay(rawAddress).uppercase(Locale.ROOT)
        return detectTypeHint(sender, body) ?: ReminderType.BILL
    }

    private fun looksPromotional(body: String): Boolean {
        if (!promoNoiseRegex.containsMatchIn(body)) return false
        return !bookingConfirmRegex.containsMatchIn(body) &&
            !pnrValueRegex.containsMatchIn(body) &&
            !billDueContextRegex.containsMatchIn(body)
    }

    private fun classifyReminderType(sender: String, body: String, combinedUpper: String): ReminderType? {
        if (trainRegex.containsMatchIn(body) || trainSenderHints.any { sender.contains(it) }) {
            if (bookingConfirmRegex.containsMatchIn(body) || pnrValueRegex.containsMatchIn(body) || trainStrongRegex.containsMatchIn(body)) {
                return ReminderType.TRAIN
            }
        }
        if (flightRegex.containsMatchIn(body) || flightSenderHints.any { sender.contains(it) }) {
            if (bookingConfirmRegex.containsMatchIn(body) || pnrValueRegex.containsMatchIn(body) || flightNumberRegex.containsMatchIn(body)) {
                return ReminderType.FLIGHT
            }
        }
        if (busRegex.containsMatchIn(body) || busSenderHints.any { sender.contains(it) }) {
            if (bookingConfirmRegex.containsMatchIn(body) || pnrValueRegex.containsMatchIn(body) || busStrongRegex.containsMatchIn(body)) {
                return ReminderType.BUS
            }
        }
        if (movieRegex.containsMatchIn(body) || movieSenderHints.any { sender.contains(it) }) {
            if (bookingConfirmRegex.containsMatchIn(body) || movieStrongRegex.containsMatchIn(body)) {
                return ReminderType.MOVIE
            }
        }
        if (billDueContextRegex.containsMatchIn(body) && billDomainRegex.containsMatchIn(combinedUpper)) {
            return ReminderType.BILL
        }
        return null
    }

    private fun detectTypeHint(sender: String, body: String): ReminderType? {
        val combined = "$sender $body".uppercase(Locale.ROOT)
        return when {
            trainRegex.containsMatchIn(body) || trainSenderHints.any { sender.contains(it) } -> ReminderType.TRAIN
            flightRegex.containsMatchIn(body) || flightSenderHints.any { sender.contains(it) } -> ReminderType.FLIGHT
            busRegex.containsMatchIn(body) || busSenderHints.any { sender.contains(it) } -> ReminderType.BUS
            movieRegex.containsMatchIn(body) || movieSenderHints.any { sender.contains(it) } -> ReminderType.MOVIE
            billDomainRegex.containsMatchIn(combined) || billDueContextRegex.containsMatchIn(body) -> ReminderType.BILL
            else -> null
        }
    }

    private data class DateTimeCandidate(
        val millis: Long,
        val hasExplicitTime: Boolean,
        val hasAmbiguousDate: Boolean = false,
        val ambiguityReason: String? = null,
        val alternateEventTimeMillis: Long? = null
    )

    private data class ParsedDateCandidate(
        val date: LocalDate,
        val isAmbiguous: Boolean = false,
        val reason: String? = null,
        val alternateDate: LocalDate? = null
    )

    private fun extractEventDateTime(
        body: String,
        type: ReminderType,
        referenceDate: LocalDate,
        zoneId: ZoneId
    ): DateTimeCandidate? {
        val contextualAnchor = when (type) {
            ReminderType.BILL -> billDateAnchorRegex
            ReminderType.MOVIE -> movieDateAnchorRegex
            ReminderType.TRAIN, ReminderType.BUS, ReminderType.FLIGHT -> travelDateAnchorRegex
        }

        // First try to parse a date right after a strong anchor phrase (e.g. "due on 05 Jan 2027").
        val anchoredMatch = contextualAnchor.find(body)
        val anchorSlice = anchoredMatch?.let { match ->
            val start = match.range.last + 1
            body.substring(start.coerceAtMost(body.length), (start + 45).coerceAtMost(body.length))
        }

        val dateFromAnchor = anchorSlice?.let { parseFirstDate(it, referenceDate) }
        val chosenDateCandidate = dateFromAnchor ?: parseFirstDate(body, referenceDate) ?: return null

        val distinctBodyDates = collectDistinctDates(body, referenceDate)
        val hasUnanchoredMultipleDates = dateFromAnchor == null && distinctBodyDates.size > 1
        val isAmbiguous = chosenDateCandidate.isAmbiguous || hasUnanchoredMultipleDates
        val reason = when {
            chosenDateCandidate.reason != null -> chosenDateCandidate.reason
            hasUnanchoredMultipleDates -> "Multiple dates found in message — please confirm"
            else -> null
        }

        val timeFromAnchor = anchorSlice?.let { parseFirstTime(it) }
        val timeFromBody = parseFirstTime(body)
        val chosenTime = timeFromAnchor ?: timeFromBody
        val effectiveTime = chosenTime ?: LocalTime.of(9, 0)

        val dateTime = LocalDateTime.of(chosenDateCandidate.date, effectiveTime)
        val millis = dateTime.atZone(zoneId).toInstant().toEpochMilli()
        val alternateMillis = chosenDateCandidate.alternateDate?.let { alt ->
            LocalDateTime.of(alt, effectiveTime).atZone(zoneId).toInstant().toEpochMilli()
        } ?: if (hasUnanchoredMultipleDates) {
            distinctBodyDates.firstOrNull { it != chosenDateCandidate.date }?.let { alt ->
                LocalDateTime.of(alt, effectiveTime).atZone(zoneId).toInstant().toEpochMilli()
            }
        } else {
            null
        }
        return DateTimeCandidate(
            millis = millis,
            hasExplicitTime = chosenTime != null,
            hasAmbiguousDate = isAmbiguous,
            ambiguityReason = reason,
            alternateEventTimeMillis = alternateMillis
        )
    }

    private fun parseFirstDate(text: String, referenceDate: LocalDate): ParsedDateCandidate? {
        // 1. yyyy-MM-dd
        isoDateRegex.find(text)?.let { match ->
            val year = match.groupValues[1].toIntOrNull()
            val month = match.groupValues[2].toIntOrNull()
            val day = match.groupValues[3].toIntOrNull()
            safeDate(year, month, day)?.let { return ParsedDateCandidate(it) }
        }

        // 2. dd MMM yyyy / dd-MMM-yy
        dayMonthNameYearRegex.find(text)?.let { match ->
            val day = match.groupValues[1].toIntOrNull()
            val month = parseMonth(match.groupValues[2])
            val year = normalizeYear(match.groupValues[3].toIntOrNull())
            safeDate(year, month, day)?.let { return ParsedDateCandidate(it) }
        }

        // 3. MMM dd, yyyy / MMM dd yyyy
        monthNameDayYearRegex.find(text)?.let { match ->
            val month = parseMonth(match.groupValues[1])
            val day = match.groupValues[2].toIntOrNull()
            val year = normalizeYear(match.groupValues[3].toIntOrNull())
            safeDate(year, month, day)?.let { return ParsedDateCandidate(it) }
        }

        // 4. dd-MM-yyyy / dd/MM/yy / dd.MM.yyyy — flag when both day and month are <= 12 and differ.
        numericDateRegex.find(text)?.let { match ->
            val first = match.groupValues[1].toIntOrNull()
            val second = match.groupValues[2].toIntOrNull()
            val year = normalizeYear(match.groupValues[3].toIntOrNull())
            safeDate(year, second, first)?.let { primary ->
                val isSwappable = first != null && second != null && first in 1..12 && second in 1..12 && first != second
                val alternate = if (isSwappable) safeDate(year, first, second) else null
                return ParsedDateCandidate(
                    date = primary,
                    isAmbiguous = alternate != null,
                    reason = if (alternate != null) "Ambiguous date (DD/MM vs MM/DD) — please confirm" else null,
                    alternateDate = alternate
                )
            }
        }

        // 5. dd MMM (without year) — roll over to next year if past by > 14 days
        dayMonthNameRegex.find(text)?.let { match ->
            val day = match.groupValues[1].toIntOrNull()
            val month = parseMonth(match.groupValues[2])
            inferYear(referenceDate, month, day)?.let { return ParsedDateCandidate(it) }
        }

        // 6. MMM dd (without year)
        monthNameDayRegex.find(text)?.let { match ->
            val month = parseMonth(match.groupValues[1])
            val day = match.groupValues[2].toIntOrNull()
            inferYear(referenceDate, month, day)?.let { return ParsedDateCandidate(it) }
        }

        // 7. Relative words
        if (tomorrowRegex.containsMatchIn(text)) return ParsedDateCandidate(referenceDate.plusDays(1))
        if (todayRegex.containsMatchIn(text)) return ParsedDateCandidate(referenceDate)

        return null
    }

    private fun collectDistinctDates(text: String, referenceDate: LocalDate): List<LocalDate> {
        val found = LinkedHashSet<LocalDate>()
        isoDateRegex.findAll(text).forEach { m ->
            safeDate(m.groupValues[1].toIntOrNull(), m.groupValues[2].toIntOrNull(), m.groupValues[3].toIntOrNull())
                ?.let(found::add)
        }
        dayMonthNameYearRegex.findAll(text).forEach { m ->
            safeDate(normalizeYear(m.groupValues[3].toIntOrNull()), parseMonth(m.groupValues[2]), m.groupValues[1].toIntOrNull())
                ?.let(found::add)
        }
        monthNameDayYearRegex.findAll(text).forEach { m ->
            safeDate(normalizeYear(m.groupValues[3].toIntOrNull()), parseMonth(m.groupValues[1]), m.groupValues[2].toIntOrNull())
                ?.let(found::add)
        }
        numericDateRegex.findAll(text).forEach { m ->
            safeDate(normalizeYear(m.groupValues[3].toIntOrNull()), m.groupValues[2].toIntOrNull(), m.groupValues[1].toIntOrNull())
                ?.let(found::add)
        }
        dayMonthNameRegex.findAll(text).forEach { m ->
            inferYear(referenceDate, parseMonth(m.groupValues[2]), m.groupValues[1].toIntOrNull())
                ?.let(found::add)
        }
        monthNameDayRegex.findAll(text).forEach { m ->
            inferYear(referenceDate, parseMonth(m.groupValues[1]), m.groupValues[2].toIntOrNull())
                ?.let(found::add)
        }
        return found.toList()
    }

    private fun parseFirstTime(text: String): LocalTime? {
        time12HourRegex.find(text)?.let { match ->
            val rawHour = match.groupValues[1].toIntOrNull() ?: return@let
            val minute = match.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return@let
            val amPm = match.groupValues[3].lowercase(Locale.ROOT).replace(".", "")
            if (rawHour !in 1..12 || minute !in 0..59) return@let
            val hour24 = when {
                amPm == "pm" && rawHour < 12 -> rawHour + 12
                amPm == "am" && rawHour == 12 -> 0
                else -> rawHour
            }
            return LocalTime.of(hour24, minute)
        }

        time24HourRegex.find(text)?.let { match ->
            val hour = match.groupValues[1].toIntOrNull() ?: return@let
            val minute = match.groupValues[2].toIntOrNull() ?: return@let
            if (hour in 0..23 && minute in 0..59) {
                return LocalTime.of(hour, minute)
            }
        }
        return null
    }

    private fun inferYear(referenceDate: LocalDate, month: Int?, day: Int?): LocalDate? {
        val candidate = safeDate(referenceDate.year, month, day) ?: return null
        return if (candidate.isBefore(referenceDate.minusDays(14))) {
            safeDate(referenceDate.year + 1, month, day) ?: candidate
        } else {
            candidate
        }
    }

    private fun normalizeYear(raw: Int?): Int? = when {
        raw == null -> null
        raw < 100 -> 2000 + raw
        raw in 2020..2100 -> raw
        else -> null
    }

    private fun safeDate(year: Int?, month: Int?, day: Int?): LocalDate? {
        if (year == null || month == null || day == null) return null
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    private fun parseMonth(raw: String): Int? {
        val key = raw.take(3).lowercase(Locale.ROOT)
        return monthLookup[key]?.value
    }

    private fun buildTrainDraft(body: String, dt: DateTimeCandidate): ParsedReminderDraft {
        val pnr = extractReferenceId(body, ReminderType.TRAIN)
        val trainNo = trainNumberRegex.find(body)?.groupValues?.get(1)
        val route = routeRegex.find(body)?.let { "${cleanPlace(it.groupValues[1])} → ${cleanPlace(it.groupValues[2])}" }
        val coachSeat = extractSeatOrCoach(body)
        val location = boardingRegex.find(body)?.groupValues?.get(1)?.let { cleanPlace(it) }
            ?: route?.substringBefore(" → ")

        val title = when {
            trainNo != null && route != null -> "Train $trainNo · $route"
            trainNo != null -> "Train $trainNo"
            route != null -> "Train · $route"
            else -> "Train Journey"
        }

        val detailParts = buildList {
            if (pnr != null) add("PNR: $pnr")
            if (coachSeat != null) add("Seat: $coachSeat")
            if (location != null && !title.contains(location, ignoreCase = true)) add("From: $location")
        }

        return ParsedReminderDraft(
            type = ReminderType.TRAIN,
            title = title,
            details = detailParts.joinToString(" · "),
            referenceId = pnr,
            location = location,
            eventTimeMillis = dt.millis,
            hasExplicitTime = dt.hasExplicitTime,
            hasAmbiguousDate = dt.hasAmbiguousDate,
            ambiguityReason = dt.ambiguityReason,
            alternateEventTimeMillis = dt.alternateEventTimeMillis
        )
    }

    private fun buildFlightDraft(sender: String, body: String, dt: DateTimeCandidate): ParsedReminderDraft {
        val pnr = extractReferenceId(body, ReminderType.FLIGHT)
        val flightNo = flightNumberRegex.find(body)?.groupValues?.get(1)?.replace(" ", "")?.uppercase(Locale.ROOT)
        val route = flightRouteRegex.find(body)?.let {
            "${it.groupValues[1].uppercase(Locale.ROOT)} → ${it.groupValues[2].uppercase(Locale.ROOT)}"
        } ?: routeRegex.find(body)?.let {
            "${cleanPlace(it.groupValues[1])} → ${cleanPlace(it.groupValues[2])}"
        }
        val airline = detectAirline(sender, body)
        val origin = route?.substringBefore(" → ")

        val title = when {
            flightNo != null && route != null -> "Flight $flightNo · $route"
            flightNo != null -> listOfNotNull(airline, flightNo).joinToString(" ")
            route != null -> "Flight · $route"
            airline != null -> "$airline Flight"
            else -> "Flight"
        }

        val detailParts = buildList {
            if (pnr != null) add("PNR: $pnr")
            terminalGateRegex.find(body)?.let { add(it.value.trim()) }
        }

        return ParsedReminderDraft(
            type = ReminderType.FLIGHT,
            title = title,
            details = detailParts.joinToString(" · "),
            referenceId = pnr,
            location = origin,
            eventTimeMillis = dt.millis,
            hasExplicitTime = dt.hasExplicitTime,
            hasAmbiguousDate = dt.hasAmbiguousDate,
            ambiguityReason = dt.ambiguityReason,
            alternateEventTimeMillis = dt.alternateEventTimeMillis
        )
    }

    private fun buildBusDraft(sender: String, body: String, dt: DateTimeCandidate): ParsedReminderDraft {
        val refId = extractReferenceId(body, ReminderType.BUS)
        val route = routeRegex.find(body)?.let { "${cleanPlace(it.groupValues[1])} → ${cleanPlace(it.groupValues[2])}" }
        val operator = detectBusOperator(sender, body)
        val seat = extractSeatOrCoach(body)
        val boarding = boardingRegex.find(body)?.groupValues?.get(1)?.let { cleanPlace(it) }

        val title = when {
            route != null -> "Bus · $route"
            operator != null -> "$operator Bus"
            else -> "Bus Journey"
        }

        val detailParts = buildList {
            if (refId != null) add("Ticket: $refId")
            if (seat != null) add("Seat: $seat")
            if (boarding != null) add("Boarding: $boarding")
        }

        return ParsedReminderDraft(
            type = ReminderType.BUS,
            title = title,
            details = detailParts.joinToString(" · "),
            referenceId = refId,
            location = boarding ?: route?.substringBefore(" → "),
            eventTimeMillis = dt.millis,
            hasExplicitTime = dt.hasExplicitTime,
            hasAmbiguousDate = dt.hasAmbiguousDate,
            ambiguityReason = dt.ambiguityReason,
            alternateEventTimeMillis = dt.alternateEventTimeMillis
        )
    }

    private fun buildMovieDraft(sender: String, body: String, dt: DateTimeCandidate): ParsedReminderDraft {
        val refId = extractReferenceId(body, ReminderType.MOVIE)
        val movieName = movieTitleRegex.find(body)?.groupValues?.get(1)
            ?.trim('"', '\'', ' ', '-', ',', '.', ':')
            ?.takeIf { it.length in 2..48 }
        val venue = movieVenueRegex.find(body)?.groupValues?.get(1)
            ?.trim(' ', ',', '.', '-', ':')
            ?.takeIf { it.length in 3..55 }
        val seats = movieSeatRegex.find(body)?.groupValues?.get(1)?.trim()

        val title = when {
            movieName != null -> movieName
            venue != null -> "Movie at $venue"
            else -> "Movie Show"
        }

        val detailParts = buildList {
            if (venue != null && !title.contains(venue, ignoreCase = true)) add(venue)
            if (seats != null) add("Seats: $seats")
            if (refId != null) add("ID: $refId")
            if (isEmpty() && sender.isNotBlank()) add(sender)
        }

        return ParsedReminderDraft(
            type = ReminderType.MOVIE,
            title = title,
            details = detailParts.joinToString(" · "),
            referenceId = refId,
            location = venue,
            eventTimeMillis = dt.millis,
            hasExplicitTime = dt.hasExplicitTime,
            hasAmbiguousDate = dt.hasAmbiguousDate,
            ambiguityReason = dt.ambiguityReason,
            alternateEventTimeMillis = dt.alternateEventTimeMillis
        )
    }

    private fun buildBillDraft(sender: String, body: String, dt: DateTimeCandidate): ParsedReminderDraft {
        val amount = amountRegex.find(body)?.value?.trim()
        val cardTail = cardTailRegex.find(body)?.groupValues?.get(1)
        val refId = cardTail?.let { "XX$it" }
            ?: extractReferenceId(body, ReminderType.BILL)

        val billKind = when {
            body.contains("credit card", ignoreCase = true) || body.contains("card ending", ignoreCase = true) -> "Credit Card Bill"
            body.contains("electricity", ignoreCase = true) || body.contains("power", ignoreCase = true) -> "Electricity Bill"
            body.contains("broadband", ignoreCase = true) || body.contains("fiber", ignoreCase = true) || body.contains("wifi", ignoreCase = true) -> "Broadband Bill"
            body.contains("postpaid", ignoreCase = true) -> "Mobile Bill"
            body.contains("gas", ignoreCase = true) -> "Gas Bill"
            body.contains("water", ignoreCase = true) -> "Water Bill"
            body.contains("insurance", ignoreCase = true) || body.contains("premium", ignoreCase = true) -> "Insurance Premium"
            body.contains("emi", ignoreCase = true) || body.contains("loan", ignoreCase = true) -> "EMI Due"
            else -> "Bill Due"
        }

        val title = when {
            billKind == "Bill Due" && sender.isNotBlank() -> "$sender Bill Due"
            cardTail != null -> "$billKind (XX$cardTail)"
            else -> billKind
        }

        val detailParts = buildList {
            if (amount != null) add("Amount: $amount")
            if (sender.isNotBlank() && !title.contains(sender, ignoreCase = true)) add(sender)
        }

        return ParsedReminderDraft(
            type = ReminderType.BILL,
            title = title,
            details = detailParts.joinToString(" · "),
            referenceId = refId,
            location = null,
            eventTimeMillis = dt.millis,
            hasExplicitTime = dt.hasExplicitTime,
            hasAmbiguousDate = dt.hasAmbiguousDate,
            ambiguityReason = dt.ambiguityReason,
            alternateEventTimeMillis = dt.alternateEventTimeMillis
        )
    }

    private fun extractReferenceId(body: String, typeHint: ReminderType?): String? {
        if (typeHint == ReminderType.TRAIN) {
            pnrValueRegex.find(body)?.groupValues?.get(1)?.let { return it.uppercase(Locale.ROOT) }
            tenDigitPnrRegex.find(body)?.value?.let { return it }
        }
        pnrValueRegex.find(body)?.groupValues?.get(1)?.let { return it.uppercase(Locale.ROOT) }
        bookingIdRegex.find(body)?.groupValues?.get(1)?.let { return it.uppercase(Locale.ROOT) }
        return null
    }

    private fun extractSeatOrCoach(body: String): String? {
        coachSeatRegex.find(body)?.let { return it.groupValues[1].trim() }
        return seatSimpleRegex.find(body)?.groupValues?.get(1)?.trim()
    }

    private fun cleanPlace(raw: String): String =
        raw.trim(' ', ',', '.', '-', ':', '(', ')')
            .split(Regex("\\s+"))
            .take(3)
            .joinToString(" ")

    private fun detectAirline(sender: String, body: String): String? {
        val text = "$sender $body".uppercase(Locale.ROOT)
        return when {
            "INDIGO" in text || Regex("\\b6E\\s*-?\\d{2,4}").containsMatchIn(text) -> "IndiGo"
            "AIR INDIA EXPRESS" in text || Regex("\\bIX\\s*-?\\d{2,4}").containsMatchIn(text) -> "Air India Express"
            "AIR INDIA" in text || Regex("\\bAI\\s*-?\\d{2,4}").containsMatchIn(text) -> "Air India"
            "AKASA" in text || Regex("\\bQP\\s*-?\\d{2,4}").containsMatchIn(text) -> "Akasa Air"
            "SPICEJET" in text || Regex("\\bSG\\s*-?\\d{2,4}").containsMatchIn(text) -> "SpiceJet"
            "VISTARA" in text -> "Vistara"
            else -> null
        }
    }

    private fun detectBusOperator(sender: String, body: String): String? {
        val text = "$sender $body".uppercase(Locale.ROOT)
        return when {
            "REDBUS" in text -> "redBus"
            "ABHIBUS" in text -> "AbhiBus"
            "KSRTC" in text -> "KSRTC"
            "MSRTC" in text -> "MSRTC"
            "TSRTC" in text || "TGSRTC" in text -> "TGSRTC"
            "APSRTC" in text -> "APSRTC"
            "GSRTC" in text -> "GSRTC"
            "RSRTC" in text -> "RSRTC"
            "TNSTC" in text || "SETC" in text -> "TNSTC"
            "VRL" in text -> "VRL"
            "ORANGE" in text -> "Orange"
            "INTRCITY" in text -> "IntrCity"
            else -> null
        }
    }

    companion object {
        private val trainSenderHints = listOf("IRCTC", "IRAIL", "CRIS", "NTES")
        private val flightSenderHints = listOf("INDIGO", "AIRIND", "SPICEJ", "AKASA", "VISTAR", "MMT", "MAKEMY", "CLEAR", "IXIGO", "GOIBIB", "YATRA")
        private val busSenderHints = listOf("REDBUS", "ABHIBU", "KSRTC", "MSRTC", "TSRTC", "TGSRTC", "APSRTC", "GSRTC", "RSRTC", "TNSTC", "VRLBUS", "INTRCT")
        private val movieSenderHints = listOf("BKMYSH", "BMS", "PVRCIN", "INOX", "CINEPL", "DISTRC", "TKTNEW", "MIRAJ")

        private val bookingConfirmRegex = Regex(
            "\\b(confirmed|booked|booking\\s+id|ticket\\s+no|pnr|e-?ticket|boarding|show\\s*time|reserved|itinerary|web\\s*check-?in)\\b",
            RegexOption.IGNORE_CASE
        )
        private val cancellationRegex = Regex(
            "\\b(cancelled|canceled|refund\\s+(?:initiated|processed|issued)|ticket\\s+cancel|booking\\s+cancel|cancel\\s+confirm)\\b",
            RegexOption.IGNORE_CASE
        )
        private val billPaidConfirmRegex = Regex(
            "\\b(thank\\s+you\\s+for\\s+(?:your\\s+)?payment|payment\\s+(?:of|received|successful)|bill\\s+paid|successfully\\s+paid)\\b",
            RegexOption.IGNORE_CASE
        )
        private val promoNoiseRegex = Regex(
            "\\b(use\\s+code|flat\\s+\\d+%?\\s*off|up\\s*to\\s+\\d+%?\\s*off|book\\s+now|cashback|offer\\s+valid|grab\\s+now|hurry|sale\\s+ends)\\b",
            RegexOption.IGNORE_CASE
        )
        private val otpLikeRegex = Regex(
            "\\b(otp|one[\\s-]?time\\s+password|verification\\s+code|do\\s+not\\s+share)\\b",
            RegexOption.IGNORE_CASE
        )

        private val trainRegex = Regex("\\b(irctc|train\\s*(?:no|number|#)?\\s*[:.-]?\\s*\\d{4,5}|indian\\s+railways|coach\\s+[A-Z0-9]+|doj\\b|berth)\\b", RegexOption.IGNORE_CASE)
        private val trainStrongRegex = Regex("\\b(train\\s*(?:no|number)?\\s*[:.-]?\\s*\\d{4,5}|doj\\b|dep(?:arture)?\\b)\\b", RegexOption.IGNORE_CASE)

        private val flightRegex = Regex("\\b(flight|airline|indigo|air\\s*india|akasa|spicejet|vistara|boarding\\s+gate|terminal\\s+\\d|web\\s*check-?in)\\b", RegexOption.IGNORE_CASE)
        private val flightNumberRegex = Regex("\\b((?:6E|AI|IX|QP|SG|UK|I5|G8)\\s*-?\\s*\\d{2,4})\\b", RegexOption.IGNORE_CASE)
        private val flightRouteRegex = Regex("\\b([A-Z]{3})\\s*(?:-|to|→|>)\\s*([A-Z]{3})\\b")

        private val busRegex = Regex("\\b(redbus|abhibus|bus\\s+ticket|bus\\s+booking|boarding\\s+point|dropping\\s+point|ksrtc|msrtc|tsrtc|tgsrtc|apsrtc|gsrtc|rsrtc|tnstc|setc|vrl\\s+travels|orange\\s+travels|intrcity)\\b", RegexOption.IGNORE_CASE)
        private val busStrongRegex = Regex("\\b(boarding\\s+point|bus\\s+ticket|bus\\s+no|reporting\\s+time|seat\\s*(?:no|#)?\\s*[:.-]?)\\b", RegexOption.IGNORE_CASE)

        private val movieRegex = Regex("\\b(bookmyshow|pvr|inox|cinepolis|ticketnew|miraj\\s+cinemas|movie\\s+ticket|show\\s*time|audi\\s*\\d|screen\\s*\\d|cinema|multiplex)\\b", RegexOption.IGNORE_CASE)
        private val movieStrongRegex = Regex("\\b(show\\s*time|audi\\s*\\d|screen\\s*\\d|tickets?\\s+(?:for|booked|confirmed))\\b", RegexOption.IGNORE_CASE)

        private val billDueContextRegex = Regex(
            "\\b(due\\s+on|due\\s+date|due\\s+by|pay\\s+by|pay\\s+before|last\\s+date(?:\\s+to\\s+pay)?|payable\\s+by|on\\s+or\\s+before|total\\s+(?:amount\\s+)?due|min(?:imum)?\\s+(?:amount\\s+)?due)\\b",
            RegexOption.IGNORE_CASE
        )
        private val billDomainRegex = Regex(
            "\\b(BILL|CREDIT\\s+CARD|CARD\\s+ENDING|ELECTRICITY|POWER|BESCOM|TATA\\s+POWER|ADANI|MSEDCL|TNEB|BROADBAND|FIBER|WIFI|POSTPAID|GAS|WATER|INSURANCE|PREMIUM|EMI|LOAN|STATEMENT)\\b"
        )

        private val pnrValueRegex = Regex("\\bPNR\\s*(?:No\\.?|Number|#)?\\s*[:.-]?\\s*([A-Z0-9]{6,12})\\b", RegexOption.IGNORE_CASE)
        private val tenDigitPnrRegex = Regex("\\b\\d{10}\\b")
        private val bookingIdRegex = Regex("\\b(?:Booking|Ticket|Tkt|Order|Ref|Conf(?:irmation)?)\\s*(?:ID|No\\.?|Number|#)\\s*[:.-]?\\s*([A-Z0-9]{5,16})\\b", RegexOption.IGNORE_CASE)
        private val trainNumberRegex = Regex("\\b(?:Train|Trn)\\s*(?:No\\.?|Number|#)?\\s*[:.-]?\\s*(\\d{4,5})\\b", RegexOption.IGNORE_CASE)
        private val routeRegex = Regex("\\bfrom\\s+([A-Za-z][A-Za-z\\s]{2,22}?)\\s+to\\s+([A-Za-z][A-Za-z\\s]{2,22}?)(?=\\s+(?:on|at|dep|doj|via|seat|pnr|is|for|dated)|[.,;]|$)", RegexOption.IGNORE_CASE)
        private val boardingRegex = Regex("\\b(?:boarding(?:\\s+point|\\s+at|\\s+from)?|from)\\s*[:.-]?\\s*([A-Za-z0-9][A-Za-z0-9\\s,&'-]{2,32}?)(?=\\s+(?:at|on|dep|seat|pnr|for|dated)|[.,;]|$)", RegexOption.IGNORE_CASE)
        private val coachSeatRegex = Regex("\\b((?:Coach|Seat|Berth)\\s*[:.-]?\\s*[A-Z0-9]+(?:\\s*[-/,]\\s*[A-Z0-9]+){0,2})\\b", RegexOption.IGNORE_CASE)
        private val seatSimpleRegex = Regex("\\bSeats?\\s*(?:No\\.?|#)?\\s*[:.-]?\\s*([A-Z0-9]+(?:\\s*,\\s*[A-Z0-9]+){0,4})\\b", RegexOption.IGNORE_CASE)
        private val terminalGateRegex = Regex("\\b(?:Terminal|Gate)\\s*[:.-]?\\s*[A-Z0-9]{1,4}\\b", RegexOption.IGNORE_CASE)

        private val movieTitleRegex = Regex("\\b(?:tickets?\\s+(?:for|to)|movie\\s*[:.-]|show\\s+for)\\s+[\"'“]?([^\"'”,;\\n]+?)[\"'”]?\\s+(?:at|on|is\\s+confirmed|confirmed|booked|for\\s+\\d)", RegexOption.IGNORE_CASE)
        private val movieVenueRegex = Regex("\\b(?:at|venue\\s*[:.-])\\s+([A-Za-z0-9][A-Za-z0-9\\s:&'-]{2,45}?)(?=\\s+(?:on|at\\s+\\d|audi|screen|seat|booking|id|tomorrow|today)|[.,;]|$)", RegexOption.IGNORE_CASE)
        private val movieSeatRegex = Regex("\\b(?:Seats?|Row)\\s*[:.-]?\\s*([A-Z]\\d{1,2}(?:\\s*,\\s*[A-Z]\\d{1,2}){0,6})\\b", RegexOption.IGNORE_CASE)

        private val amountRegex = Regex("(?:₹|Rs\\.?|INR)\\s*[\\d,]+(?:\\.\\d{1,2})?", RegexOption.IGNORE_CASE)
        private val cardTailRegex = Regex("\\b(?:card|a/c|acct|account)\\s*(?:ending|no\\.?|#)?\\s*(?:with\\s+)?(?:X+|\\*+)?(\\d{4})\\b", RegexOption.IGNORE_CASE)

        private val billDateAnchorRegex = Regex("\\b(due\\s+on|due\\s+date|due\\s+by|pay\\s+by|pay\\s+before|last\\s+date(?:\\s+to\\s+pay)?|payable\\s+by|on\\s+or\\s+before)\\b\\s*[:.-]?", RegexOption.IGNORE_CASE)
        private val movieDateAnchorRegex = Regex("\\b(show\\s*time|show\\s+on|on|date)\\b\\s*[:.-]?", RegexOption.IGNORE_CASE)
        private val travelDateAnchorRegex = Regex("\\b(doj|dep(?:arture)?(?:\\s+on|\\s+at)?|boarding(?:\\s+on|\\s+at)?|journey\\s+date|travel\\s+date|dated|on)\\b\\s*[:.-]?", RegexOption.IGNORE_CASE)

        private val isoDateRegex = Regex("\\b(20\\d{2})-(\\d{1,2})-(\\d{1,2})\\b")
        private val dayMonthNameYearRegex = Regex("\\b(\\d{1,2})(?:st|nd|rd|th)?[\\s/-]+(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)[\\s/,-]+(\\d{2,4})\\b", RegexOption.IGNORE_CASE)
        private val monthNameDayYearRegex = Regex("\\b(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)[\\s.-]+(\\d{1,2})(?:st|nd|rd|th)?[\\s,-]+(\\d{2,4})\\b", RegexOption.IGNORE_CASE)
        private val numericDateRegex = Regex("\\b(\\d{1,2})[./-](\\d{1,2})[./-](\\d{2,4})\\b")
        private val dayMonthNameRegex = Regex("\\b(\\d{1,2})(?:st|nd|rd|th)?[\\s-]+(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\\b", RegexOption.IGNORE_CASE)
        private val monthNameDayRegex = Regex("\\b(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)[\\s.-]+(\\d{1,2})(?:st|nd|rd|th)?\\b", RegexOption.IGNORE_CASE)
        private val tomorrowRegex = Regex("\\btomorrow\\b", RegexOption.IGNORE_CASE)
        private val todayRegex = Regex("\\btoday\\b", RegexOption.IGNORE_CASE)

        private val time12HourRegex = Regex("\\b(\\d{1,2})(?:[:.](\\d{2}))?\\s*(a\\.?m\\.?|p\\.?m\\.?)\\b", RegexOption.IGNORE_CASE)
        private val time24HourRegex = Regex("\\b([01]?\\d|2[0-3]):([0-5]\\d)(?:\\s*(?:hrs?|ist))?\\b", RegexOption.IGNORE_CASE)

        private val monthLookup: Map<String, Month> = mapOf(
            "jan" to Month.JANUARY,
            "feb" to Month.FEBRUARY,
            "mar" to Month.MARCH,
            "apr" to Month.APRIL,
            "may" to Month.MAY,
            "jun" to Month.JUNE,
            "jul" to Month.JULY,
            "aug" to Month.AUGUST,
            "sep" to Month.SEPTEMBER,
            "oct" to Month.OCTOBER,
            "nov" to Month.NOVEMBER,
            "dec" to Month.DECEMBER
        )
    }
}
