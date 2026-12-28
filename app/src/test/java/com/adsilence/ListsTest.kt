package com.adsilence

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** What is accepted as a list, and which downloads are kept. */
class ListsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun list(text: String, name: String = "new.txt") = File(folder.root, name).apply { writeText(text) }
    private fun rules(n: Int) = (1..n).joinToString("\n") { "||ad$it.example.com^" }
    private fun source(id: String) = Sources.ALL.first { it.id == id }

    @Test fun acceptsOrdinaryLists() {
        assertNull(ListCheck.problem(list("! Title\n||ads.com^\n@@||shop.com^"), null))
        assertNull(ListCheck.problem(list("! only rules DNS cannot use\n##.banner"), null))
    }

    @Test fun refusesListsThatBlockNeededSites() {
        for (rule in listOf("||google.com^", "||github.com^", "0.0.0.0 web.whatsapp.com", "||co.in^", "||co.uk^")) {
            assertNotNull(rule, ListCheck.problem(list(rules(10) + "\n" + rule), null))
        }
    }

    @Test fun refusesListsThatLetAdsThrough() {
        assertNotNull(ListCheck.problem(list(rules(10) + "\n@@||doubleclick.net^"), null))
    }

    @Test fun refusesWebPages() {
        assertNotNull(ListCheck.problem(list("\n  <!DOCTYPE html><html>Sign in to Wi-Fi"), null))
    }

    @Test fun refusesListsThatChangedTooMuch() {
        val old = list(rules(3000), "old.txt")
        assertNull(ListCheck.problem(list(rules(2500)), old))
        assertNotNull(ListCheck.problem(list(rules(500)), old))
        assertNotNull(ListCheck.problem(list(rules(13_000)), old))
        assertNull("without an older copy", ListCheck.problem(list(rules(500)), null))
        assertNull("small lists vary", ListCheck.problem(list(rules(2)), list(rules(300), "small.txt")))
    }

    @Test fun removesOnlyWhatIsNotUsed() {
        val used = list("a", "hagezi-pro.txt")
        val include = list("a", "ublock-filters--old.txt")
        val other = list("a", "hagezi-pro-plus.txt")
        val sources = listOf(source("hagezi-pro"), source("ublock-filters"))
        assertEquals(setOf(include, other), Sources.unused(folder.root, listOf(used), sources, true).toSet())
        assertEquals("a failed download keeps older files", listOf(other), Sources.unused(folder.root, listOf(used), sources, false))
    }

    @Test fun countsAndSearchesEachListByItself() {
        list("||ads.com^", "ublock-filters.txt")
        list("||more.com^", "ublock-filters--part.txt")
        list("||ads.com^\n||pro.com^", "hagezi-pro-plus.txt")
        val dir = folder.root
        assertEquals(21, Sources.bytes(dir, source("ublock-filters")))
        assertEquals(0, Sources.bytes(dir, source("hagezi-pro")))
        assertEquals(42, Sources.bytes(dir))
        assertTrue(Sources.blocks(dir, source("ublock-filters"), "x.more.com"))
        assertFalse(Sources.blocks(dir, source("ublock-filters"), "pro.com"))
        assertTrue(Sources.blocks(dir, source("hagezi-pro-plus"), "pro.com"))
    }

    /** Runs only when ADSILENCE_LISTS points to a folder of downloaded lists. */
    @Test fun acceptsTheRealLists() {
        val dir = System.getenv("ADSILENCE_LISTS")
        assumeTrue(dir != null)
        for (file in File(dir!!).listFiles()!!) assertNull(file.name, ListCheck.problem(file, file))
    }
}
