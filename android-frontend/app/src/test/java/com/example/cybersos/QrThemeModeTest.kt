package com.example.cybersos

import org.junit.Assert.assertEquals
import org.junit.Test

class QrThemeModeTest {
    @Test
    fun storedValuesRestoreEachThemeMode() {
        assertEquals(QrThemeMode.LIGHT, QrThemeMode.fromStorageValue("light"))
        assertEquals(QrThemeMode.DARK, QrThemeMode.fromStorageValue("dark"))
        assertEquals(QrThemeMode.SYSTEM, QrThemeMode.fromStorageValue("system"))
    }

    @Test
    fun missingOrUnknownStoredValueUsesSystemMode() {
        assertEquals(QrThemeMode.SYSTEM, QrThemeMode.fromStorageValue(null))
        assertEquals(QrThemeMode.SYSTEM, QrThemeMode.fromStorageValue("unknown"))
    }
}
