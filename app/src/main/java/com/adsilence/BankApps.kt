package com.adsilence

/** Recognises banking and payment apps, which often refuse to run while a VPN is on. */
object BankApps {
    private val KNOWN = setOf(
        "net.one97.paytm", "com.phonepe.app", "in.org.npci.upiapp",
        "com.google.android.apps.nbu.paisa.user", "com.google.android.apps.walletnfcrel",
        "com.samsung.android.spay", "com.samsung.android.spaylite",
        "com.sbi.lotusintouch", "com.sbi.SBIFreedomPlus", "com.snapwork.hdfc",
        "com.csam.icici.bank.imobile", "com.axis.mobile", "com.msf.kbank.mobile",
        "com.dreamplug.androidapp", "com.mobikwik_new", "com.freecharge.android",
        "com.zerodha.kite3", "com.nextbillion.groww", "com.paypal.android.p2pmobile",
        "com.revolut.revolut",
        "in.gokiwi.kiwitpap", "money.jupiter",
        "com.ge.capital.konysbiapp", // SBI Card
        "com.Version1", // PNB ONE
        "com.kotak811mobilebankingapp.instantsavingsupiscanandpayrecharge",
    )
    private const val DIGITAL_RUPEE = "org.npci.token." // each bank has its own app
    private val WORDS = setOf("bank", "banking", "netbanking", "mobilebanking", "upi", "bhim", "wallet", "payments")
    private val SPLIT = Regex("[^a-z0-9]+")

    fun matches(packageName: String, label: String): Boolean {
        if (packageName in KNOWN || packageName.startsWith(DIGITAL_RUPEE)) return true
        val words = "$packageName $label".lowercase().split(SPLIT)
        return words.any { it in WORDS || (it.length > 5 && it.endsWith("bank")) }
    }
}
