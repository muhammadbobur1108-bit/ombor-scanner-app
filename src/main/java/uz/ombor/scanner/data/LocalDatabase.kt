package uz.ombor.scanner.data

import android.content.Context
import androidx.room.*

@Dao
interface WarehouseDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBoxes(boxes: List<BoxEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBoxItems(items: List<BoxItemEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBarcodes(barcodes: List<ProductBarcodeEntity>)

    @Query("DELETE FROM boxes")
    suspend fun clearBoxes()

    @Query("DELETE FROM box_items")
    suspend fun clearBoxItems()

    @Query("DELETE FROM product_barcodes")
    suspend fun clearBarcodes()

    @Query("SELECT * FROM boxes WHERE qrCode = :qr LIMIT 1")
    suspend fun getBox(qr: String): BoxEntity?

    @Query("SELECT * FROM box_items WHERE boxQr = :qr ORDER BY color, size")
    suspend fun getBoxItems(qr: String): List<BoxItemEntity>

    @Query("UPDATE box_items SET qtyCurrent = :newQty WHERE id = :itemId")
    suspend fun updateItemQty(itemId: Int, newQty: Int)

    @Query("UPDATE boxes SET status = :status, totalCurrent = :totalCurrent WHERE qrCode = :qr")
    suspend fun updateBoxStatus(qr: String, status: String, totalCurrent: Int)

    @Query("SELECT * FROM product_barcodes WHERE barcode = :barcode LIMIT 1")
    suspend fun getProductBarcode(barcode: String): ProductBarcodeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProductBarcode(entity: ProductBarcodeEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueueEvent(event: SyncEventEntity)

    @Query("SELECT * FROM sync_queue WHERE synced = 0 ORDER BY clientTimestamp ASC")
    suspend fun getPendingEvents(): List<SyncEventEntity>

    @Query("SELECT COUNT(*) FROM sync_queue WHERE synced = 0")
    suspend fun getPendingCount(): Int

    @Query("DELETE FROM sync_queue WHERE eventUuid IN (:uuids)")
    suspend fun deleteSyncedEvents(uuids: List<String>)
}

@Database(
    entities = [BoxEntity::class, BoxItemEntity::class, ProductBarcodeEntity::class, SyncEventEntity::class],
    version = 1,
    exportSchema = false
)
abstract class LocalDatabase : RoomDatabase() {
    abstract fun dao(): WarehouseDao

    companion object {
        @Volatile private var instance: LocalDatabase? = null

        fun get(context: Context): LocalDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    LocalDatabase::class.java,
                    "ombor_offline.db"
                ).build().also { instance = it }
            }
        }
    }
}
