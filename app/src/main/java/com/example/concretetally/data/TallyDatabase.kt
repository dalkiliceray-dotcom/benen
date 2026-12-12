package com.example.concretetally.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "concrete_tallies")
data class ConcreteTally(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),

    // 0. Döküm / Batch Bilgileri (Pour & Batch Tracking)
    val batchNo: String = "",
    val dokumAlani: String = "",
    val dokumElemani: String = "",

    // 1. Üst Bilgi / Üretici Firma (Supplier Header)
    val ureticiFirma: String = "",
    val ureticiAdres: String = "",
    val mersisNo: String = "",
    val ticSicNo: String = "",
    val ureticiVergiInfo: String = "",
    val ureticiTelefon: String = "",

    // 2. İrsaliye & Üretim Tarih/Saat Bilgileri (Waybill & Production Timing)
    val irsaliyeNo: String = "",
    val duzenlemeTarihi: String = "",
    val fiiliSevkTarihi: String = "",
    val uretimTarihi: String = "",
    val uretimSaati: String = "",

    // 3. Müşteri & Şantiye Bilgileri (Customer & Site Info)
    val musteriAdi: String = "",
    val musteriAdres: String = "",
    val vergiDairesi: String = "",
    val vergiNo: String = "",
    val santiyeAdi: String = "",
    val santiyeAdres: String = "",

    // 4. Beton Sınıfı, Miktar & Teknik Özellikler (Concrete Mix & Technical Specs)
    val betonSinifi: String = "",
    val betonKodu: String = "",
    val dokumSekli: String = "",
    val betonMiktari: Double = 0.0,
    val basincDayanimi: String = "",
    val uyumluluk7_28: String = "",
    val cevreselEtki: String = "",
    val cimentoTipi: String = "",
    val kivamSinifi: String = "",
    val mineralKatkiTipi: String = "",
    val dmax: String = "",
    val kimyasalKatkiTipi: String = "",
    val klorurIcerigi: String = "",
    val ilaveKatki: String = "",
    val yogunluk: String = "",

    // 5. Pompa & Mikser Araç/Şoför Bilgileri (Pump & Mixer Fleet)
    val pompaPlaka: String = "",
    val pompaSoforu: String = "",
    val mikserPlaka: String = "",
    val mikserSoforu: String = "",

    // 6. Şantiye Döküm Saatleri & Teslim Onayı (Site Timing & Sign-off)
    val santiyeVarisSaati: String = "",
    val bosaltmaBaslama: String = "",
    val bosaltmaBitirme: String = "",
    val teslimEden: String = "",
    val teslimAlan: String = "",

    // 7. Ham QR & OCR Verileri (Raw QR & OCR Backup)
    val qrKodVerisi: String = "",
    val rawOcrText: String = ""
)

@Dao
interface TallyDao {
    @Query("SELECT * FROM concrete_tallies ORDER BY createdAt DESC")
    fun getAllTallies(): Flow<List<ConcreteTally>>

    @Query("SELECT * FROM concrete_tallies ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLatestTally(): ConcreteTally?

    @Query("SELECT COUNT(*) FROM concrete_tallies WHERE irsaliyeNo = :irsaliyeNo AND irsaliyeNo != ''")
    suspend fun countByIrsaliyeNo(irsaliyeNo: String): Int

    @Query("SELECT COUNT(*) FROM concrete_tallies WHERE qrKodVerisi = :qrData AND qrKodVerisi != ''")
    suspend fun countByQrData(qrData: String): Int

    @Query("""
        SELECT * FROM concrete_tallies
        WHERE (:tallyQuery = '' OR irsaliyeNo LIKE '%' || :tallyQuery || '%')
          AND (:dateQuery = '' 
               OR duzenlemeTarihi LIKE '%' || :dateQuery || '%'
               OR fiiliSevkTarihi LIKE '%' || :dateQuery || '%'
               OR uretimTarihi LIKE '%' || :dateQuery || '%')
          AND (:batchQuery = ''
               OR batchNo LIKE '%' || :batchQuery || '%'
               OR dokumAlani LIKE '%' || :batchQuery || '%'
               OR dokumElemani LIKE '%' || :batchQuery || '%')
        ORDER BY createdAt DESC
    """)
    fun searchTallies(tallyQuery: String, dateQuery: String, batchQuery: String): Flow<List<ConcreteTally>>

    @Query("SELECT * FROM concrete_tallies ORDER BY createdAt ASC")
    suspend fun getAllForExport(): List<ConcreteTally>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAndGetId(tally: ConcreteTally): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(tally: ConcreteTally)

    @Update
    suspend fun update(tally: ConcreteTally)

    @Delete
    suspend fun delete(tally: ConcreteTally)
}

@Database(entities = [ConcreteTally::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun tallyDao(): TallyDao

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "beton_sevk_fisi_v3_db"
                ).build().also { INSTANCE = it }
            }
    }
}
