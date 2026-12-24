package uz.ombor.scanner.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "boxes")
data class BoxEntity(
    @PrimaryKey val qrCode: String,
    val id: Int,
    val orderNo: String,
    val boxNo: String,
    val sortGrade: String,
    val status: String,
    val totalInitial: Int,
    val totalCurrent: Int
)

@Entity(tableName = "box_items")
data class BoxItemEntity(
    @PrimaryKey val id: Int,
    val boxQr: String,
    val model: String,
    val naimenovaniya: String,
    val color: String,
    val size: String,
    val qtyInitial: Int,
    val qtyCurrent: Int
)

@Entity(tableName = "product_barcodes")
data class ProductBarcodeEntity(
    @PrimaryKey val barcode: String,
    val model: String,
    val color: String,
    val size: String
)

@Entity(tableName = "sync_queue")
data class SyncEventEntity(
    @PrimaryKey val eventUuid: String,
    val type: String, // CONFIRM | INVENTORY_SCAN | OUT | RETURN | BIND_BARCODE
    val boxQr: String,
    val boxItemId: Int? = null,
    val size: String = "",
    val color: String = "",
    val model: String = "",
    val qty: Int = 1,
    val scannedProductCode: String = "",
    val note: String = "",
    val clientTimestamp: String,
    val synced: Boolean = false
)
