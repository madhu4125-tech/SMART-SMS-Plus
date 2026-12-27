package com.smartsmsplus.domain.reminder

import com.smartsmsplus.domain.model.ReminderParseResult
import com.smartsmsplus.domain.model.ReminderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class ReminderParserTest {
    private val parser = ReminderParser()
    private val ist = ZoneId.of("Asia/Kolkata")
    private val dec27_2026 = LocalDateTime.of(2026, 12, 27, 10, 0).atZone(ist).toInstant().toEpochMilli()

    @Test
    fun parsesBookMyShowMovieTicket() {
        val result = parser.parse(
            rawAddress = "VK-BKMYSH-S",
            body = "Your tickets for Interstellar at PVR AMB Cinemas on 28 Dec 2026 at 7:30 PM are confirmed. Seats: F10, F11. Booking ID: BMS998877.",
            receivedAtMillis = dec27_2026,
            zoneId = ist
        )

        assertTrue(result is ReminderParseResult.Booking)
        val draft = (result as ReminderParseResult.Booking).draft
        assertEquals(ReminderType.MOVIE, draft.type)
        assertEquals("Interstellar", draft.title)
        assertEquals("BMS998877", draft.referenceId)
        assertTrue(draft.details.contains("F10, F11"))
        val dt = Instant.ofEpochMilli(draft.eventTimeMillis).atZone(ist).toLocalDateTime()
        assertEquals(LocalDateTime.of(2026, 12, 28, 19, 30), dt)
    }

    @Test
    fun parsesIrctcTrainBooking() {
        val result = parser.parse(
            rawAddress = "VM-IRCTCS-S",
            body = "PNR: 4521893041, Train No: 12727 from Secunderabad to Visakhapatnam, DOJ: 29-12-2026, Dep: 17:15, Coach B2-34. Ticket confirmed.",
            receivedAtMillis = dec27_2026,
            zoneId = ist
        )

        assertTrue(result is ReminderParseResult.Booking)
        val draft = (result as ReminderParseResult.Booking).draft
        assertEquals(ReminderType.TRAIN, draft.type)
        assertEquals("4521893041", draft.referenceId)
        assertTrue(draft.title.contains("12727"))
        assertTrue(draft.details.contains("4521893041"))
        val dt = Instant.ofEpochMilli(draft.eventTimeMillis).atZone(ist).toLocalDateTime()
        assertEquals(LocalDateTime.of(2026, 12, 29, 17, 15), dt)
    }

    @Test
    fun parsesRedBusTicketWithYearRollover() {
        val result = parser.parse(
            rawAddress = "AD-REDBUS-S",
            body = "redBus ticket confirmed! PNR: RB882211 from Hyderabad to Bengaluru on 03 Jan at 10:15 PM. Seat: L4. Boarding point: Ameerpet.",
            receivedAtMillis = dec27_2026,
            zoneId = ist
        )

        assertTrue(result is ReminderParseResult.Booking)
        val draft = (result as ReminderParseResult.Booking).draft
        assertEquals(ReminderType.BUS, draft.type)
        assertEquals("RB882211", draft.referenceId)
        assertTrue(draft.details.contains("L4"))
        val dt = Instant.ofEpochMilli(draft.eventTimeMillis).atZone(ist).toLocalDateTime()
        assertEquals(LocalDateTime.of(2027, 1, 3, 22, 15), dt)
    }

    @Test
    fun parsesFlightConfirmation() {
        val result = parser.parse(
            rawAddress = "AX-INDIGO-S",
            body = "IndiGo Flight 6E-204 HYD-BLR on 02 Jan 2027 at 06:45 hrs is confirmed. PNR: AB12CD. Terminal 1.",
            receivedAtMillis = dec27_2026,
            zoneId = ist
        )

        assertTrue(result is ReminderParseResult.Booking)
        val draft = (result as ReminderParseResult.Booking).draft
        assertEquals(ReminderType.FLIGHT, draft.type)
        assertEquals("AB12CD", draft.referenceId)
        assertTrue(draft.title.contains("6E-204") || draft.title.contains("6E"))
        val dt = Instant.ofEpochMilli(draft.eventTimeMillis).atZone(ist).toLocalDateTime()
        assertEquals(LocalDateTime.of(2027, 1, 2, 6, 45), dt)
    }

    @Test
    fun parsesCreditCardBillDueDateAndSkipsPaidBills() {
        val due = parser.parse(
            rawAddress = "HDFCBK-T",
            body = "Statement generated for HDFC Credit Card ending XX1234. Total amount due Rs. 14,250.00 due on 05 Jan 2027.",
            receivedAtMillis = dec27_2026,
            zoneId = ist
        )

        assertTrue(due is ReminderParseResult.Booking)
        val draft = (due as ReminderParseResult.Booking).draft
        assertEquals(ReminderType.BILL, draft.type)
        assertEquals("XX1234", draft.referenceId)
        assertTrue(draft.details.contains("14,250"))
        val dt = Instant.ofEpochMilli(draft.eventTimeMillis).atZone(ist).toLocalDateTime()
        assertEquals(LocalDateTime.of(2027, 1, 5, 9, 0), dt)

        val paid = parser.parse(
            rawAddress = "HDFCBK-T",
            body = "Thank you for your payment of Rs. 14,250.00 towards HDFC Credit Card ending XX1234 received on 27 Dec 2026.",
            receivedAtMillis = dec27_2026,
            zoneId = ist
        )
        assertEquals(ReminderParseResult.None, paid)
    }

    @Test
    fun detectsCancellationWithReferenceId() {
        val result = parser.parse(
            rawAddress = "VM-IRCTCS-S",
            body = "Ticket cancelled for PNR: 4521893041. Refund initiated to original payment method.",
            receivedAtMillis = dec27_2026,
            zoneId = ist
        )

        assertTrue(result is ReminderParseResult.Cancellation)
        val cancellation = result as ReminderParseResult.Cancellation
        assertEquals("4521893041", cancellation.referenceId)
        assertEquals(ReminderType.TRAIN, cancellation.typeHint)
    }

    @Test
    fun ignoresPromotionsAndOtps() {
        val promo = parser.parse(
            rawAddress = "AD-BKMYSH-P",
            body = "Flat 50% off on movie tickets this weekend! Use code MOVIE50. Book now before 29 Dec 2026.",
            receivedAtMillis = dec27_2026,
            zoneId = ist
        )
        assertEquals(ReminderParseResult.None, promo)

        val otp = parser.parse(
            rawAddress = "VM-IRCTCS-S",
            body = "482913 is your OTP for IRCTC login on 27 Dec 2026 at 10:05 AM. Do not share with anyone.",
            receivedAtMillis = dec27_2026,
            zoneId = ist
        )
        assertEquals(ReminderParseResult.None, otp)
    }

    @Test
    fun distinguishesExplicitTimeFromDefaultNineAm() {
        val withTime = parser.parse(
            rawAddress = "VK-BKMYSH-S",
            body = "Your tickets for Dune at PVR on 28 Dec 2026 at 7:30 PM are confirmed. Booking ID: BMS112233.",
            receivedAtMillis = dec27_2026,
            zoneId = ist
        ) as ReminderParseResult.Booking
        assertTrue(withTime.draft.hasExplicitTime)

        val defaultTime = parser.parse(
            rawAddress = "HDFCBK-T",
            body = "HDFC Credit Card ending XX1234 bill due on 05 Jan 2027. Total amount due Rs. 4,500.",
            receivedAtMillis = dec27_2026,
            zoneId = ist
        ) as ReminderParseResult.Booking
        org.junit.Assert.assertFalse(defaultTime.draft.hasExplicitTime)
        val dt = Instant.ofEpochMilli(defaultTime.draft.eventTimeMillis).atZone(ist).toLocalDateTime()
        assertEquals(LocalDateTime.of(2027, 1, 5, 9, 0), dt)
    }

    @Test
    fun flagsAmbiguousNumericAndUnanchoredMultipleDates() {
        val ambiguousNumeric = parser.parse(
            rawAddress = "VM-IRCTCS-S",
            body = "PNR: 4521893041, Train No: 12727, DOJ: 03/04/2027, Dep: 17:15. Ticket confirmed.",
            receivedAtMillis = dec27_2026,
            zoneId = ist
        ) as ReminderParseResult.Booking
        assertTrue(ambiguousNumeric.draft.hasAmbiguousDate)
        val primary = Instant.ofEpochMilli(ambiguousNumeric.draft.eventTimeMillis).atZone(ist).toLocalDate()
        val alternate = Instant.ofEpochMilli(ambiguousNumeric.draft.alternateEventTimeMillis!!).atZone(ist).toLocalDate()
        assertEquals(java.time.LocalDate.of(2027, 4, 3), primary)
        assertEquals(java.time.LocalDate.of(2027, 3, 4), alternate)

        val unambiguousNumeric = parser.parse(
            rawAddress = "VM-IRCTCS-S",
            body = "PNR: 4521893041, Train No: 12727, DOJ: 29/12/2026, Dep: 17:15. Ticket confirmed.",
            receivedAtMillis = dec27_2026,
            zoneId = ist
        ) as ReminderParseResult.Booking
        org.junit.Assert.assertFalse(unambiguousNumeric.draft.hasAmbiguousDate)

        val multipleUnanchored = parser.parse(
            rawAddress = "AD-REDBUS-S",
            body = "redBus ticket confirmed! PNR: RB556677 booked 27 Dec 2026, travel 29 Dec 2026 at 10:00 PM.",
            receivedAtMillis = dec27_2026,
            zoneId = ist
        ) as ReminderParseResult.Booking
        assertTrue(multipleUnanchored.draft.hasAmbiguousDate)
        assertTrue(multipleUnanchored.draft.alternateEventTimeMillis != null)
    }
}
