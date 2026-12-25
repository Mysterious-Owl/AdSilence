package com.adsilence

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.widget.Toast

/**
 * Invisible screen that turns protection on, asking for VPN permission if needed. The check
 * lives here, not in the widget, because VpnService.prepare() disconnects any other VPN.
 */
class TurnOnActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // still waiting for the permission dialog
        val consent = VpnService.prepare(this)
        if (consent != null) startActivityForResult(consent, 1) else turnOn()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode == RESULT_OK) turnOn() else {
            Toast.makeText(this, R.string.vpn_denied, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun turnOn() {
        AdVpnService.start(this)
        finish()
    }
}
