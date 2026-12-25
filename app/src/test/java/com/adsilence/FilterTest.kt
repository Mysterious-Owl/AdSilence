package com.adsilence

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class FilterTest {
    private fun compile(text: String) =
        Blocklist.Builder().also { FilterParser.parse(text.lineSequence(), it) }.build()

    @Test fun domainRuleCoversSubdomainsOnly() {
        val b = compile("||ads.com^")
        assertTrue(b.isBlocked("ads.com"))
        assertTrue(b.isBlocked("x.y.ads.com"))
        assertFalse(b.isBlocked("myads.com"))
        assertFalse(b.isBlocked("com"))
        assertFalse(b.isBlocked(""))
        assertFalse(b.isBlocked("ads.com.evil.net"))
    }

    @Test fun hostsEntryIsExact() {
        val b = compile("# note\n0.0.0.0 ads.com # why\n127.0.0.1\tlocalhost\n0.0.0.0 0.0.0.0")
        assertEquals(1, b.size)
        assertTrue(b.isBlocked("ads.com"))
        assertFalse(b.isBlocked("www.ads.com"))
    }

    @Test fun skipsRulesDnsCannotExpress() {
        val b = compile(
            """
            ||a.com^${'$'}third-party
            ||b.com^${'$'}popup
            ||c.com^${'$'}script,domain=x.com
            ||d.com/ads/
            ||e.com^*/banner
            ||1.2.3.4^
            ||f.*^
            example.com##.ad
            ! comment
            """.trimIndent(),
        )
        assertEquals(0, b.size)
    }

    @Test fun wholePageOptionsBlock() {
        assertTrue(compile("||bad.com^\$doc").isBlocked("bad.com"))
        assertTrue(compile("||bad.com^\$all").isBlocked("bad.com"))
    }

    @Test fun exceptionsAndBadfilterWin() {
        val b = compile("||ads.com^\n@@||ok.ads.com^\n||oops.com^\n||oops.com^\$badfilter\n@@||ads.com^\$ghide")
        assertTrue(b.isBlocked("ads.com"))
        assertFalse(b.isBlocked("ok.ads.com"))
        assertFalse(b.isBlocked("oops.com"))
    }

    @Test fun cnameExceptionExemptsTheSite() {
        val b = compile("||tracker.net^\n@@||good.com^\$cname")
        assertTrue(b.isExempt("www.good.com") && b.isExempt("good.com"))
        assertFalse(b.isExempt("notgood.com"))
    }

    @Test fun badfilterAlsoCancelsHostsEntries() {
        assertFalse(compile("0.0.0.0 t.co\n||t.co^\$badfilter").isBlocked("t.co"))
    }

    @Test fun eachStrengthHasOneHageziList() {
        for (s in Strength.entries) {
            assertEquals(1, ListUpdater.sourcesFor(s).count { it.id.startsWith("hagezi") })
        }
        val before = "ublock-filters ublock-badware ublock-privacy ublock-quick-fixes ublock-unbreak " +
            "easylist easyprivacy hagezi-light stevenblack"
        assertEquals(before.split(' '), ListUpdater.sourcesFor(Strength.BALANCED).map { it.id })
    }

    @Test fun recognisesDomains() {
        for (s in listOf("a.com", "x-1.y_2.co.in", "1.2.3.com")) assertTrue(s, FilterParser.isDomain(s))
        for (s in listOf("", "com", ".com", "a.", "a..b", "1.2.3.4", "a b.com", "*.com", "a".repeat(64) + ".com")) {
            assertFalse(s, FilterParser.isDomain(s))
        }
    }

    @Test fun conditionsAndIncludes() {
        val builder = Blocklist.Builder()
        val includes = FilterParser.parse(
            """
            !#if env_firefox
            ||no.com^
            !#include no.txt
            !#else
            ||yes.com^
            !#endif
            !#if !env_firefox && ext_ublock
            !#include yes.txt
            !#endif
            """.trimIndent().lineSequence(), builder,
        )
        assertEquals(listOf("yes.txt"), includes)
        assertTrue(builder.build().isBlocked("yes.com"))
        assertFalse(builder.build().isBlocked("no.com"))
    }

    @Test fun survivesSavingAndLoading() {
        val file = File.createTempFile("blocklist", ".bin")
        try {
            compile("||ads.com^\n0.0.0.0 one.net\n@@||ok.ads.com^").save(file)
            val b = Blocklist.load(file)
            assertTrue(b.isBlocked("ads.com") && b.isBlocked("one.net"))
            assertFalse(b.isBlocked("ok.ads.com"))
        } finally {
            file.delete()
        }
    }

    @Test fun rejectsDamagedFiles() {
        val file = File.createTempFile("blocklist", ".bin")
        try {
            compile("||ads.com^").save(file)
            val good = file.readBytes()
            for (n in 0 until good.size) {
                file.writeBytes(good.copyOf(n))
                assertThrows("length $n", java.io.IOException::class.java) { Blocklist.load(file) }
            }
        } finally {
            file.delete()
        }
    }

    /** Runs only when ADSILENCE_LISTS points to a folder of downloaded lists. */
    @Test fun realListsBlockAdsButNotEverydaySites() {
        val dir = System.getenv("ADSILENCE_LISTS")
        assumeTrue(dir != null)
        val all = File(dir!!).listFiles()!!.map { it.nameWithoutExtension }
        val optional = ListUpdater.SOURCES.map { it.id } + "hagezi-doh" // others are uBlock's, always used
        val ads = "googleads.g.doubleclick.net pagead2.googlesyndication.com unityads.unity3d.com " +
            "ms.applovin.com app-measurement.com an.facebook.com"
        val sites = "google.com www.google.com youtube.com www.youtube.com i.ytimg.com facebook.com graph.facebook.com " +
            "instagram.com whatsapp.com web.whatsapp.com amazon.in flipkart.com paytm.com phonepe.com hotstar.com " +
            "netflix.com spotify.com github.com raw.githubusercontent.com play.googleapis.com fcm.googleapis.com " +
            "mtalk.google.com connectivitycheck.gstatic.com fonts.gstatic.com firebaseinstallations.googleapis.com " +
            "reddit.com x.com t.co linkedin.com telegram.org irctc.co.in onlinesbi.sbi hdfcbank.com wikipedia.org " +
            "cloudflare.com apple.com microsoft.com swiggy.com zomato.com uber.com olacabs.com"
        var previous = 0
        for (strength in Strength.entries) {
            val used = ListUpdater.sourcesFor(strength).map { it.id } + "hagezi-doh"
            val builder = Blocklist.Builder()
            for (name in all) if (name !in optional || name in used) {
                File(dir, "$name.txt").useLines { FilterParser.parse(it, builder) }
            }
            val b = builder.build()
            println("REAL LIST SIZE $strength ${b.size}")
            assertTrue("$strength blocks more than the step before", b.size > previous)
            previous = b.size
            assertEquals("$strength", emptyList<String>(), ads.split(' ').filterNot(b::isBlocked))
            assertEquals("$strength", emptyList<String>(), sites.split(' ').filter(b::isBlocked))
            assertTrue(b.isBlocked("cloudflare-dns.com") && b.isBlocked("dns.google"))
        }
    }
}
