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
                        showBanner("${if (mode == Mode.OUT) "RASXOD" else "VOZVRAT"}: Korobka ochildi. Endi mahsulotni skanerlang!", "#FEF3C
