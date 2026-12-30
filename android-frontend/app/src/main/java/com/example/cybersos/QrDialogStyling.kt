package com.example.cybersos

import android.content.Context
import android.content.DialogInterface
import android.widget.TextView
import androidx.appcompat.app.AlertDialog

internal fun AlertDialog.applyQrColors(
    context: Context,
    positiveButtonColor: Int = R.color.qr_primary
) {
    window?.setBackgroundDrawableResource(R.drawable.qr_dialog_bg)
    findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.setTextColor(
        context.getColor(R.color.qr_text_primary)
    )
    findViewById<TextView>(android.R.id.message)?.setTextColor(
        context.getColor(R.color.qr_text_secondary)
    )
    getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(context.getColor(positiveButtonColor))
    getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(context.getColor(R.color.qr_primary))
    getButton(DialogInterface.BUTTON_NEUTRAL)?.setTextColor(context.getColor(R.color.qr_primary))
}
