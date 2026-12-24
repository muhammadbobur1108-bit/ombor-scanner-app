package uz.ombor.scanner

import android.content.Context
import android.content.IntentFilter
import android.graphics.Color
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import uz.ombor.scanner.api.ApiClient
import uz.ombor.scanner.data.*
import uz.ombor.scanner.databinding.ActivityMainBinding
import uz.ombor.scanner.scanner.ScannerReceiver
import uz.ombor.scanner.sync.SyncManager
import java.time.Instant
import java.util.UUID

class MainActivity : AppCompatActivity() {

    enum class Mode { CONFIRM, INVENTORY, OUT, RETURN }

    private lateinit var binding: ActivityMainBinding
    private lateinit var db: LocalDatabase
    private lateinit var dao: WarehouseDao
    private lateinit var api: ApiClient
    private lateinit var syncManager: SyncManager
    private lateinit var scannerReceiver: ScannerReceiver
    private var toneGen: ToneGenerator? = null

    private var mode: Mode = Mode.CONFIRM
    private var activeBoxQr: String? = null
    private val prefs by lazy { getSharedPreferences("ombor_wms_v2", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        db = LocalDatabase.get(this)
        dao = db.dao()
        api = ApiClient({ getServerUrl() }, { getToken() })
        syncManager = SyncManager(dao, api, getScannerDeviceId())
        toneGen = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90)
        scannerReceiver = ScannerReceiver { code -> runOnUiThread { handleScan(code) } }

        binding.etServerUrl.setText(getServerUrl())
        setupAuthUI()
        setupScannerUI()

        if (getToken().isNotBlank()) showMainView() else showLoginView()
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter().apply { ScannerReceiver.SUPPORTED_ACTIONS.forEach { addAction(it) } }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(scannerReceiver, filter, RECEIVER_EXPORTED)
        } else {
            registerReceiver(scannerReceiver, filter)
        }
    }

    override fun onPause() {
        super.onPause()
        unregisterReceiver(scannerReceiver)
    }

    private fun getServerUrl(): String =
        prefs.getString("server_url", "http://192.168.35.100:4050") ?: "http://192.168.35.100:4050"

    private fun getToken(): String = prefs.getString("auth_token", "") ?: ""
    private fun getScannerDeviceId(): String = Build.MODEL.ifBlank { "MITSU-HC50" }

    private fun showLoginView() {
        binding.loginView.visibility = View.VISIBLE
        binding.mainView.visibility = View.GONE
    }

    private fun showMainView() {
        binding.loginView.visibility = View.GONE
        binding.mainView.visibility = View.VISIBLE
        val name = prefs.getString("full_name", "") ?: ""
        val roleUz = when (prefs.getString("role", "")) { "ADMIN" -> "Administrator"; "MANAGER" -> "Mudir"; else -> "Operator" }
        binding.tvUserBadge.text = "$name ($roleUz)"
        updateModeUI()
        refreshSyncBadge()
        triggerSync(silent = true)
        binding.etScanInput.requestFocus()
    }

    private fun setupAuthUI() {
        binding.btnLogin.setOnClickListener {
            val url = binding.etServerUrl.text.toString().trim()
            val user = binding.etUsername.text.toString().trim()
            val pass = binding.etPassword.text.toString()
            if (url.isEmpty() || user.isEmpty() || pass.isEmpty()) {
                binding.tvLoginError.text = "Server IP, login va parolni kiriting"
                binding.tvLoginError.visibility = View.VISIBLE
                return@setOnClickListener
            }
            prefs.edit().putString("server_url", url).apply()
            binding.tvLoginError.visibility = View.GONE
            lifecycleScope.launch {
                try {
                    val res = api.login(user, pass, getScannerDeviceId())
                    val u = res.getJSONObject("user")
                    prefs.edit()
                        .putString("auth_token", res.getString("token"))
                        .putString("username", u.optString("username"))
                        .putString("full_name", u.optString("full_name"))
                        .putString("role", u.optString("role"))
                        .apply()
                    binding.etPassword.text?.clear()
                    showMainView()
                } catch (e: Exception) {
                    binding.tvLoginError.text = e.message ?: "Kirishda xatolik"
                    binding.tvLoginError.visibility = View.VISIBLE
                }
            }
        }

        binding.btnLogout.setOnClickListener {
            lifecycleScope.launch {
                api.logout()
                prefs.edit().remove("auth_token").apply()
                activeBoxQr = null
                showLoginView()
            }
        }
    }

    private fun setupScannerUI() {
        binding.btnModeConfirm.setOnClickListener { switchMode(Mode.CONFIRM) }
        binding.btnModeInventory.setOnClickListener { switchMode(Mode.INVENTORY) }
        binding.btnModeOut.setOnClickListener { switchMode(Mode.OUT) }
        binding.btnModeReturn.setOnClickListener { switchMode(Mode.RETURN) }

        binding.btnResetBox.setOnClickListener {
            activeBoxQr = null
            binding.tvBoxHeader.text = "Korobka tanlanmagan"
            binding.tvBoxMeta.text = ""
            binding.itemsContainer.removeAllViews()
            showBanner("Korobka QR kodini skanerlang.", "#E2E8F0", "#0F172A")
            binding.etScanInput.requestFocus()
        }

        binding.btnSync.setOnClickListener { triggerSync(silent = false) }

        binding.etScanInput.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_DONE ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                val code = binding.etScanInput.text.toString().trim()
                binding.etScanInput.text?.clear()
                if (code.isNotEmpty()) handleScan(code)
                true
            } else false
        }
    }

    private fun switchMode(next: Mode) {
        mode = next
        if (next == Mode.CONFIRM || next == Mode.INVENTORY) activeBoxQr = null
        updateModeUI()
        binding.etScanInput.requestFocus()
    }

    private fun updateModeUI() {
        val blue = Color.parseColor("#2563EB")
        val idle = Color.parseColor("#64748B")
        binding.btnModeConfirm.setBackgroundColor(if (mode == Mode.CONFIRM) blue else idle)
        binding.btnModeInventory.setBackgroundColor(if (mode == Mode.INVENTORY) Color.parseColor("#4F46E5") else idle)
        binding.btnModeOut.setBackgroundColor(if (mode == Mode.OUT) Color.parseColor("#E11D48") else idle)
        binding.btnModeReturn.setBackgroundColor(if (mode == Mode.RETURN) Color.parseColor("#059669") else idle)

        val msg = when (mode) {
            Mode.CONFIRM -> "TEKSHIRISH: Korobka QR kodini skanerlang."
            Mode.INVENTORY -> "INVENTARIZATSIYA: Korobka QR kodini skanerlang."
            Mode.OUT -> if (activeBoxQr == null) "RASXOD (1/2): Korobka QR skanerlang." else "RASXOD (2/2): Mahsulotni skanerlang!"
            Mode.RETURN -> if (activeBoxQr == null) "VOZVRAT (1/2): Korobka QR skanerlang." else "VOZVRAT (2/2): Mahsulotni skanerlang!"
        }
        showBanner(msg, "#E2E8F0", "#0F172A")
    }

    private fun handleScan(code: String) {
        if (getToken().isBlank()) return
        lifecycleScope.launch {
            val box = dao.getBox(code)
            when (mode) {
                Mode.CONFIRM -> {
                    if (box == null) { feedbackError("Korobka topilmadi: $code"); return@launch }
                    activeBoxQr = box.qrCode
                    dao.enqueueEvent(SyncEventEntity(UUID.randomUUID().toString(), "CONFIRM", box.qrCode, clientTimestamp = Instant.now().toString()))
                    if (box.status == "CREATED") dao.updateBoxStatus(box.qrCode, "IN_STOCK", box.totalCurrent)
                    renderBox(box.qrCode)
                    feedbackOk("Tasdiqlandi: ${box.orderNo} / №${box.boxNo}")
                    refreshSyncBadge(); triggerSync(true)
                }
                Mode.INVENTORY -> {
                    if (box == null) { feedbackError("Korobka topilmadi: $code"); return@launch }
                    activeBoxQr = box.qrCode
                    dao.enqueueEvent(SyncEventEntity(UUID.randomUUID().toString(), "INVENTORY_SCAN", box.qrCode, clientTimestamp = Instant.now().toString()))
                    renderBox(box.qrCode)
                    feedbackOk("Inventarizatsiya: ${box.orderNo} / №${box.boxNo}")
                    refreshSyncBadge(); triggerSync(true)
                }
                Mode.OUT, Mode.RETURN -> {
                    if (box != null) {
                        activeBoxQr = box.qrCode
                        renderBox(box.qrCode)
                        val modeLabel = if (mode == Mode.OUT) "RASXOD" else "VOZVRAT"
                        showBanner("$modeLabel: Korobka ochildi. Endi mahsulotni skanerlang!", "#FEF3C7", "#92400E")
                        beepShort(); return@launch
                    }
                    val currentQr = activeBoxQr ?: run { feedbackError("Avval korobka QR kodini skanerlang!"); return@launch }
                    processProductScan(currentQr, code, mode)
                }
            }
        }
    }

    private suspend fun processProductScan(boxQr: String, productCode: String, currentMode: Mode) {
        val items = dao.getBoxItems(boxQr)
        if (items.isEmpty()) { feedbackError("Korobka ichida mahsulot yo‘q"); return }
        val mapping = dao.getProductBarcode(productCode)
        val matched = mapping?.let { m ->
            items.firstOrNull { it.size.equals(m.size, true) && (m.color.isBlank() || it.color.equals(m.color, true)) }
        }
        if (matched != null) {
            applyMovement(boxQr, matched, productCode, currentMode, 1)
        } else if (items.size == 1) {
            bindBarcodeAndApply(boxQr, items.first(), productCode, currentMode)
        } else {
            val labels = items.map { "${it.size} (${it.color}) — Qoldiq: ${it.qtyCurrent}" }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("Shtrix-kodni razmerga bog‘lash")
                .setItems(labels) { _, which -> lifecycleScope.launch { bindBarcodeAndApply(boxQr, items[which], productCode, currentMode) } }
                .setNegativeButton("Bekor", null)
                .show()
        }
    }

    private suspend fun bindBarcodeAndApply(boxQr: String, item: BoxItemEntity, productCode: String, currentMode: Mode) {
        dao.insertProductBarcode(ProductBarcodeEntity(productCode, item.model, item.color, item.size))
        dao.enqueueEvent(SyncEventEntity(UUID.randomUUID().toString(), "BIND_BARCODE", boxQr, color = item.color, model = item.model, size = item.size, scannedProductCode = productCode, clientTimestamp = Instant.now().toString()))
        applyMovement(boxQr, item, productCode, currentMode, 1)
    }

    private suspend fun applyMovement(boxQr: String, item: BoxItemEntity, productCode: String, currentMode: Mode, qty: Int) {
        val type = if (currentMode == Mode.OUT) "OUT" else "RETURN"
        val newQty = if (currentMode == Mode.OUT) item.qtyCurrent - qty else item.qtyCurrent + qty
        if (newQty < 0) { feedbackError("DIQQAT: ${item.size} qoldig‘i 0!"); return }
        dao.updateItemQty(item.id, newQty)
        val updated = dao.getBoxItems(boxQr)
        val curr = updated.sumOf { it.qtyCurrent }
        val init = updated.sumOf { it.qtyInitial }
        dao.updateBoxStatus(boxQr, when { curr <= 0 -> "EMPTY"; curr < init -> "PARTIAL"; else -> "IN_STOCK" }, curr)
        dao.enqueueEvent(SyncEventEntity(UUID.randomUUID().toString(), type, boxQr, item.id, item.size, item.color, item.model, qty, productCode, clientTimestamp = Instant.now().toString()))
        renderBox(boxQr)
        feedbackOk("${if (currentMode == Mode.OUT) "RASXOD -1" else "VOZVRAT +1"}: ${item.size} (${item.color}) -> $newQty")
        refreshSyncBadge(); triggerSync(true)
    }

    private suspend fun renderBox(qr: String) {
        val box = dao.getBox(qr) ?: return
        val items = dao.getBoxItems(qr)
        binding.tvBoxHeader.text = "${box.orderNo}  ·  Korobka №${box.boxNo}"
        val stUz = when (box.status) { "CREATED" -> "Yaratilgan"; "IN_STOCK" -> "Omborda"; "PARTIAL" -> "Qisman rasxod"; "EMPTY" -> "Bo‘sh"; else -> box.status }
        binding.tvBoxMeta.text = "QR: ${box.qrCode}  ·  $stUz  ·  Jami: ${box.totalCurrent}/${box.totalInitial}"
        binding.itemsContainer.removeAllViews()
        items.forEach {
            val row = TextView(this).apply {
                text = "${it.size}  (${it.color}) — ${it.qtyCurrent} / ${it.qtyInitial}\n${it.model}"
                textSize = 14f; setTextColor(Color.parseColor("#0F172A"))
                setPadding(14, 12, 14, 12); setBackgroundColor(Color.parseColor("#F1F5F9"))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, 8) }
            }
            binding.itemsContainer.addView(row)
        }
    }

    private fun refreshSyncBadge() {
        lifecycleScope.launch {
            val c = dao.getPendingCount()
            binding.tvSyncStatus.text = if (c > 0) "Navbatda: $c amal (oflayn)" else "Barchasi sinxronlangan"
        }
    }

    private fun triggerSync(silent: Boolean) {
        lifecycleScope.launch {
            val res = syncManager.syncAll()
            refreshSyncBadge()
            if (!silent) if (res.success) feedbackOk(res.message) else showBanner(res.message, "#FEF3C7", "#92400E")
        }
    }

    private fun showBanner(text: String, bgHex: String, fgHex: String) {
        binding.tvBanner.text = text
        binding.tvBanner.setBackgroundColor(Color.parseColor(bgHex))
        binding.tvBanner.setTextColor(Color.parseColor(fgHex))
    }

    private fun feedbackOk(msg: String) { showBanner(msg, "#DCFCE7", "#166534"); beepShort() }
    private fun feedbackError(msg: String) {
        showBanner(msg, "#FEE2E2", "#991B1B")
        toneGen?.startTone(ToneGenerator.TONE_SUP_ERROR, 250)
        (getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)?.vibrate(VibrationEffect.createOneShot(220, VibrationEffect.DEFAULT_AMPLITUDE))
    }
    private fun beepShort() { toneGen?.startTone(ToneGenerator.TONE_PROP_BEEP, 100) }
}
