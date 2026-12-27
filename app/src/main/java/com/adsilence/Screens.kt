package com.adsilence

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.view.View
import android.widget.TextView
import android.widget.Toast

// Shorthands shared by the screens.

fun Activity.onClick(id: Int, action: () -> Unit) = findViewById<View>(id).setOnClickListener { action() }

fun Activity.open(screen: Class<out Activity>) = startActivity(Intent(this, screen))

fun Activity.toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

fun Activity.explain(title: Int, message: Int) {
    AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton(R.string.ok, null).show()
}

/** Leaves the view alone when nothing changed, as screens refresh every second. */
fun Activity.setText(id: Int, value: CharSequence) {
    val view = findViewById<TextView>(id)
    if (view.text.toString() != value.toString()) view.text = value
}

fun Activity.setShown(id: Int, shown: Boolean) {
    findViewById<View>(id).visibility = if (shown) View.VISIBLE else View.GONE
}
