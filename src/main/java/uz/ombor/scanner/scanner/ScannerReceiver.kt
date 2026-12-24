package uz.ombor.scanner.scanner

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * MITSU HC-50 va boshqa Android TSD skanerlar uchun Broadcast qabul qiluvchi.
 * Skaner sozlamalarida Broadcast Action sifatida quyidagilardan birini ishlatsa bo'ladi
 * (yoki oddiy Keyboard Wedge -> Enter rejimida ham EditText orqali ishlaydi).
 */
class ScannerReceiver(private val onCodeScanned: (String) -> Unit) : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        intent ?: return
        val raw = intent.getStringExtra("scannerdata")
            ?: intent.getStringExtra("data")
            ?: intent.getStringExtra("barcode_string")
            ?: intent.getStringExtra("value")
            ?: intent.getStringExtra("com.symbol.datawedge.data_string")
            ?: return
        val clean = raw.trim()
        if (clean.isNotEmpty()) {
            onCodeScanned(clean)
        }
    }

    companion object {
        val SUPPORTED_ACTIONS = listOf(
            "android.intent.ACTION_DECODE_DATA",
            "com.android.server.scannerservice.broadcast",
            "nlscan.action.SCANNER_RESULT",
            "uz.ombor.scanner.SCAN"
        )
    }
}
