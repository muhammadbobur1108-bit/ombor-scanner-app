package uz.ombor.scanner.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import uz.ombor.scanner.data.SyncEventEntity
import java.util.concurrent.TimeUnit

class ApiClient(
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private fun base(): String = baseUrlProvider().trim().trimEnd('/')

    suspend fun login(username: String, password: String, deviceId: String): JSONObject =
        withContext(Dispatchers.IO) {
            val body = JSONObject().apply {
                put("username", username)
                put("password", password)
                put("device_id", deviceId)
                put("client_type", "ANDROID")
            }.toString()
            val req = Request.Builder()
                .url("${base()}/api/auth/login")
                .post(body.toRequestBody(jsonType))
                .build()
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string() ?: "{}"
                val json = JSONObject(text)
                if (!resp.isSuccessful) throw Exception(json.optString("error", "Login xatosi"))
                json
            }
        }

    suspend fun logout() = withContext(Dispatchers.IO) {
        val tok = tokenProvider()
        if (tok.isBlank()) return@withContext
        val req = Request.Builder()
            .url("${base()}/api/auth/logout")
            .header("Authorization", "Bearer $tok")
            .post("{}".toRequestBody(jsonType))
            .build()
        runCatching { client.newCall(req).execute().close() }
    }

    suspend fun fetchSnapshot(): JSONObject = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${base()}/api/sync/snapshot")
            .header("Authorization", "Bearer ${tokenProvider()}")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("Server javobi: ${resp.code}")
            JSONObject(resp.body?.string() ?: "{}")
        }
    }

    suspend fun pushEvents(events: List<SyncEventEntity>, deviceId: String): JSONObject =
        withContext(Dispatchers.IO) {
            val arr = JSONArray()
            events.forEach { ev ->
                arr.put(JSONObject().apply {
                    put("event_uuid", ev.eventUuid)
                    put("type", ev.type)
                    put("box_qr", ev.boxQr)
                    if (ev.boxItemId != null) put("box_item_id", ev.boxItemId)
                    put("size", ev.size)
                    put("color", ev.color)
                    put("model", ev.model)
                    put("qty", ev.qty)
                    put("scanned_product_code", ev.scannedProductCode)
                    put("device_id", deviceId)
                    put("note", ev.note)
                    put("client_timestamp", ev.clientTimestamp)
                })
            }
            val payload = JSONObject().put("events", arr).toString()
            val req = Request.Builder()
                .url("${base()}/api/sync/events")
                .header("Authorization", "Bearer ${tokenProvider()}")
                .post(payload.toRequestBody(jsonType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw Exception("Sync xato: ${resp.code}")
                JSONObject(resp.body?.string() ?: "{}")
            }
        }
}
