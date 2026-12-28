package com.adsilence

import java.io.File

/**
 * Looks at a downloaded list before it replaces the copy on the phone. Lists are only data and cannot
 * run anything, but a damaged or tampered one could block sites everyone needs or let ads through.
 */
object ListCheck {
    const val MAX_FILE_BYTES = 20L * 1024 * 1024 // the largest list is about 6 MB
    const val MAX_LINE_BYTES = 256 * 1024
    const val MAX_INCLUDES = 40 // uBlock's main list has about a dozen
    private const val MAX_RULES = 1_000_000 // the largest list has about 250,000

    /** Smaller lists may well change this much from one day to the next. */
    private const val COMPARE_FROM = 1000

    /** No list has a reason to block one of these. Some stand for their whole ending, such as "co.in". */
    private val NEEDED = listOf(
        "www.google.com", "play.googleapis.com", "fonts.gstatic.com", "mtalk.google.com", "www.youtube.com",
        "raw.githubusercontent.com", "ublockorigin.github.io", "github.com", "web.whatsapp.com", "g.whatsapp.net",
        "www.apple.com", "www.microsoft.com", "www.wikipedia.org", "www.cloudflare.com", "www.amazon.in",
        "www.irctc.co.in", "www.onlinesbi.sbi", "www.hdfcbank.com", "www.phonepe.com", "paytm.com",
        "www.india.gov.in", "www.bbc.co.uk", "www.abc.net.au",
    )

    /** No list has a reason to make an exception for one of these. */
    private val ADS = listOf(
        "googleads.g.doubleclick.net", "pagead2.googlesyndication.com", "unityads.unity3d.com", "ms.applovin.com",
    )

    /** What is wrong with [new], for the log, or null. [old] is the copy that it would replace. */
    fun problem(new: File, old: File?): String? {
        if (startsLikeWebPage(new)) return "is a web page"
        val list = compile(new)
        NEEDED.find(list::isBlocked)?.let { return "blocks $it" }
        ADS.find(list::isExempt)?.let { return "allows $it" }
        if (list.size > MAX_RULES) return "has ${list.size} rules"
        val before = old?.let { compile(it).size } ?: 0
        if (before >= COMPARE_FROM && list.size !in before / 3..before * 4L) return "went from $before to ${list.size} rules"
        return null
    }

    private fun compile(file: File) =
        Blocklist.Builder().also { out -> file.useLines { FilterParser.parse(it, out) } }.build()

    /** Wi-Fi sign-in pages answer every request with a page of their own. */
    private fun startsLikeWebPage(file: File) =
        file.useLines { lines -> lines.firstOrNull { it.isNotBlank() }?.trimStart('\uFEFF', ' ', '\t')?.startsWith("<") == true }
}
