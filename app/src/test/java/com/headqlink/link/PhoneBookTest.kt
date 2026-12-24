package com.headqlink.link

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config as RConfig

@RunWith(RobolectricTestRunner::class)
@RConfig(sdk = [35], application = android.app.Application::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
class PhoneBookTest {
    private var id = 0L
    private fun e(name: String, number: String, rank: Int = 1, star: Boolean = false, contact: Long = ++id) = PhoneBook.Entry().apply {
        this.name = name; this.number = number; this.rank = rank; this.star = star; this.contact = contact
    }

    private val book = listOf(e("Anna Muster", "+41 79 000 00 01"), e("Anna Beispiel", "079 000 00 02", star = true),
        e("Jörg Müller", "079 000 00 03"), e("Garage Strauss", "044 000 00 04"), e("李雷", "079 000 00 05"))
    private val de = "rufe|ruf|anrufen|bitte|mal|an"

    private fun found(q: String) = PhoneBook.find(book, q, de, 4).map { it.name }

    @Test fun spokenNamesAreFound() {
        assertEquals(listOf("Anna Muster"), found("Rufe bitte Anna Muster an"))
        assertEquals(listOf("Anna Beispiel", "Anna Muster"), found("Anna"))
        assertEquals(listOf("Jörg Müller"), found("Jorg Muller"))
        assertEquals(listOf("Garage Strauss"), found("Garage Strauß"))
        assertEquals(listOf("Garage Strauss"), found("Garag"))
        assertEquals(listOf("李雷"), found("李雷"))
        assertEquals(emptyList<String>(), found("Peter"))
        assertEquals(emptyList<String>(), found("Anna Peter"))
        assertEquals(emptyList<String>(), found("  "))
    }

    @Test fun oneWrongLetterIsStillClose() {
        assertTrue(PhoneBook.close("meier", "meyer"))
        assertTrue(PhoneBook.close("maier", "maiers"))
        assertFalse(PhoneBook.close("meier", "muster"))
        assertFalse(PhoneBook.close("anna", "nana"))
    }

    @Test fun theSameNumberCountsOnce() {
        assertEquals(PhoneBook.tail("+41 79 123 45 67"), PhoneBook.tail("079 123 45 67"))
        assertNotEquals(PhoneBook.tail("117"), PhoneBook.tail("118"))
        val l = PhoneBook.distinct(listOf(e("Anna", "+41791234567", 2, contact = 1), e("Anna", "079 123 45 67", 0, contact = 1), e("Anna", "044 1", contact = 1)))
        assertEquals(listOf("079 123 45 67", "044 1"), l.map { it.number })
    }

    @Test fun favoritesUseTheBestNumber() {
        val l = listOf(e("A", "1", 2, true, 1), e("A", "2", 1, true, 1), e("B", "3"), e("C", "4", 2, true, 3), e("D", "5", 2, true, 4))
        assertEquals(listOf("2", "4"), PhoneBook.favorites(l, 2).map { it.number })
    }

    @Test fun spokenNumbers() {
        assertEquals("0791234567", PhoneBook.number("079 123 45 67"))
        assertEquals("+41791234567", PhoneBook.number("+41 79 123 45 67"))
        assertNull(PhoneBook.number("Anna"))
        assertNull(PhoneBook.number("12"))
    }

    @Test fun withoutPermissionNothingIsReadNorDialled() {
        val c = org.robolectric.RuntimeEnvironment.getApplication()
        assertTrue(PhoneBook.contacts(c).isEmpty())
        assertTrue(PhoneBook.recents(c, 3).isEmpty())
        assertEquals(PhoneBook.Dial.NO_PERMISSION, PhoneBook.dial(c, "0791234567"))
    }
}
