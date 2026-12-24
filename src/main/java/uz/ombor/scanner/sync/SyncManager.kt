package uz.ombor.scanner.sync

import uz.ombor.scanner.api.ApiClient
import uz.ombor.scanner.data.*

class SyncManager(
    private val dao: WarehouseDao,
    private val api: ApiClient,
    private val deviceId: String
) {
    data class SyncResult(
        val success: Boolean,
        val pushedCount: Int = 0,
        val conflictCount: Int = 0,
        val downloadedBoxes: Int = 0,
        val message: String = ""
    )

    suspend fun syncAll(): SyncResult {
        return try {
            // 1) Avval oflayn navbatdagi barcha operatsiyalarni serverga jo'natish
            val pending = dao.getPendingEvents()
            var pushed = 0
            var conflicts = 0
            if (pending.isNotEmpty()) {
                val resp = api.pushEvents(pending, deviceId)
                val results = resp.optJSONArray("results")
                val doneUuids = mutableListOf<String>()
                if (results != null) {
                    for (i in 0 until results.length()) {
                        val r = results.getJSONObject(i)
                        val uuid = r.optString("event_uuid")
                        val status = r.optString("status")
                        if (status == "applied" || status == "duplicate" || status == "conflict") {
                            doneUuids.add(uuid)
                            pushed++
                            if (status == "conflict") conflicts++
                        }
                    }
                }
                if (doneUuids.isNotEmpty()) {
                    dao.deleteSyncedEvents(doneUuids)
                }
            }

            // 2) Serverdan eng so'nggi korobka va shtrix-kod nusxasini yuklab olish
            val snap = api.fetchSnapshot()
            val boxesArr = snap.optJSONArray("boxes")
            val boxEntities = mutableListOf<BoxEntity>()
            val itemEntities = mutableListOf<BoxItemEntity>()

            if (boxesArr != null) {
                for (i in 0 until boxesArr.length()) {
                    val b = boxesArr.getJSONObject(i)
                    val qr = b.getString("qr_code")
                    boxEntities.add(
                        BoxEntity(
                            qrCode = qr,
                            id = b.getInt("id"),
                            orderNo = b.optString("order_no"),
                            boxNo = b.optString("box_no"),
                            sortGrade = b.optString("sort_grade"),
                            status = b.optString("status"),
                            totalInitial = b.optInt("total_initial"),
                            totalCurrent = b.optInt("total_current")
                        )
                    )
                    val itemsArr = b.optJSONArray("items")
                    if (itemsArr != null) {
                        for (j in 0 until itemsArr.length()) {
                            val it = itemsArr.getJSONObject(j)
                            itemEntities.add(
                                BoxItemEntity(
                                    id = it.getInt("id"),
                                    boxQr = qr,
                                    model = it.optString("model"),
                                    naimenovaniya = it.optString("naimenovaniya"),
                                    color = it.optString("color"),
                                    size = it.optString("size"),
                                    qtyInitial = it.optInt("qty_initial"),
                                    qtyCurrent = it.optInt("qty_current")
                                )
                            )
                        }
                    }
                }
            }

            val barcodesArr = snap.optJSONArray("product_barcodes")
            val barcodeEntities = mutableListOf<ProductBarcodeEntity>()
            if (barcodesArr != null) {
                for (i in 0 until barcodesArr.length()) {
                    val bc = barcodesArr.getJSONObject(i)
                    barcodeEntities.add(
                        ProductBarcodeEntity(
                            barcode = bc.getString("barcode"),
                            model = bc.optString("model"),
                            color = bc.optString("color"),
                            size = bc.optString("size")
                        )
                    )
                }
            }

            dao.clearBoxes()
            dao.clearBoxItems()
            dao.clearBarcodes()
            dao.insertBoxes(boxEntities)
            dao.insertBoxItems(itemEntities)
            dao.insertBarcodes(barcodeEntities)

            SyncResult(
                success = true,
                pushedCount = pushed,
                conflictCount = conflicts,
                downloadedBoxes = boxEntities.size,
                message = "OK: $pushed yuborildi, ${boxEntities.size} korobka keshlandi" +
                        (if (conflicts > 0) " ($conflicts konflikt!)" else "")
            )
        } catch (e: Exception) {
            SyncResult(
                success = false,
                message = "Oflayn: ${e.message ?: "Serverga ulanib bo‘lmadi"}"
            )
        }
    }
}
