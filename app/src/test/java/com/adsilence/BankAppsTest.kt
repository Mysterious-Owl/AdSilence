package com.adsilence

import org.junit.Assert.*
import org.junit.Test

class BankAppsTest {
    @Test fun goesByPackageOrName() {
        assertTrue(BankApps.matches("com.phonepe.app", "PhonePe"))
        assertTrue(BankApps.matches("com.example.x", "HDFC Bank"))
        assertTrue(BankApps.matches("com.canarabank.mobility", "ai1"))
        assertFalse(BankApps.matches("com.android.chrome", "Chrome"))
        assertFalse(BankApps.matches("com.whatsapp", "WhatsApp"))
        assertFalse(BankApps.matches("com.x.occupied", "Cupid"))
    }

    @Test fun recognisesBankAppsWithoutTheirNames() {
        val apps = "com.csam.icici.bank.imobile com.google.android.apps.nbu.paisa.user com.ge.capital.konysbiapp " +
            "com.phonepe.app org.npci.token.hdfc com.dreamplug.androidapp in.org.npci.upiapp net.one97.paytm " +
            "in.gokiwi.kiwitpap com.hdfcbank.android.now com.ausmallfinancebank.amb com.unitybank.app.mobilebanking " +
            "com.idfcfirstbank.optimus money.jupiter com.axis.mobile com.Version1 com.sbi.lotusintouch " +
            "com.kotak811mobilebankingapp.instantsavingsupiscanandpayrecharge"
        assertEquals(emptyList<String>(), apps.split(' ').filterNot { BankApps.matches(it, "") })
    }

    @Test fun leavesOtherAppsAlone() {
        val apps = mapOf(
            "com.whatsapp" to "WhatsApp", "com.google.android.youtube" to "YouTube", "com.spotify.music" to "Spotify",
            "com.instagram.android" to "Instagram", "in.swiggy.android" to "Swiggy", "com.android.chrome" to "Chrome",
        )
        assertEquals(emptySet<String>(), apps.filter { BankApps.matches(it.key, it.value) }.keys)
    }
}
