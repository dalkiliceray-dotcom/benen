package com.example.concretetally.export

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.concretetally.data.ConcreteTally
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.IndexedColors
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.io.File
import java.io.FileOutputStream

object ExcelExporter {

    fun exportAndShare(context: Context, tallies: List<ConcreteTally>, filePrefix: String = "Beton_Sevk_Fisleri") {
        val workbook = XSSFWorkbook()
        val sheet = workbook.createSheet("Beton Sevk Fişleri")

        val headerStyle = workbook.createCellStyle().apply {
            fillForegroundColor = IndexedColors.GREY_25_PERCENT.index
            fillPattern = FillPatternType.SOLID_FOREGROUND
            setFont(workbook.createFont().apply { bold = true })
        }

        val headers = listOf(
            "İrsaliye No",
            "Batch No",
            "Döküm Alanı (Blok/Kat)",
            "Döküm Yapılan Eleman",
            "Düzenleme Tarihi",
            "Fiili Sevk Tarihi",
            "Üretim Tarihi",
            "Üretim Saati",
            "Müşteri Adı",
            "Müşteri Adres",
            "Vergi Dairesi",
            "Vergi No",
            "Şantiye Adı",
            "Şantiye Adres",
            "Beton Sınıfı",
            "Beton Kodu",
            "Döküm Şekli",
            "Beton Miktarı (m³)", // Column R (index 17)
            "Pompa Plaka",
            "Pompa Şoförü",
            "Mikser Plaka",
            "Mikser Şoförü",
            "B. Dayanım",
            "7/28 Uyumlu",
            "Çevresel Etki",
            "Çimento Tipi",
            "Kıvam Sınıfı",
            "M. Katkı Tipi",
            "Dmax",
            "K. Katkı Tipi",
            "Klorür İçeriği",
            "İlave Katkı",
            "Yoğunluk",
            "Şantiye Varış Saati",
            "Boşaltma Başlama",
            "Boşaltma Bitirme",
            "Teslim Eden",
            "Teslim Alan",
            "Üretici Firma",
            "Mersis No",
            "Tic. Sic. No",
            "Üretici Telefon",
            "QR Kod Ham Verisi"
        )

        val headerRow = sheet.createRow(0)
        headers.forEachIndexed { colIndex, title ->
            headerRow.createCell(colIndex).apply {
                setCellValue(title)
                cellStyle = headerStyle
            }
        }

        tallies.forEachIndexed { index, t ->
            val row = sheet.createRow(index + 1)
            row.createCell(0).setCellValue(t.irsaliyeNo)
            row.createCell(1).setCellValue(t.batchNo)
            row.createCell(2).setCellValue(t.dokumAlani)
            row.createCell(3).setCellValue(t.dokumElemani)
            row.createCell(4).setCellValue(t.duzenlemeTarihi)
            row.createCell(5).setCellValue(t.fiiliSevkTarihi)
            row.createCell(6).setCellValue(t.uretimTarihi)
            row.createCell(7).setCellValue(t.uretimSaati)
            row.createCell(8).setCellValue(t.musteriAdi)
            row.createCell(9).setCellValue(t.musteriAdres)
            row.createCell(10).setCellValue(t.vergiDairesi)
            row.createCell(11).setCellValue(t.vergiNo)
            row.createCell(12).setCellValue(t.santiyeAdi)
            row.createCell(13).setCellValue(t.santiyeAdres)
            row.createCell(14).setCellValue(t.betonSinifi)
            row.createCell(15).setCellValue(t.betonKodu)
            row.createCell(16).setCellValue(t.dokumSekli)
            row.createCell(17).setCellValue(t.betonMiktari) // Column R (index 17)
            row.createCell(18).setCellValue(t.pompaPlaka)
            row.createCell(19).setCellValue(t.pompaSoforu)
            row.createCell(20).setCellValue(t.mikserPlaka)
            row.createCell(21).setCellValue(t.mikserSoforu)
            row.createCell(22).setCellValue(t.basincDayanimi)
            row.createCell(23).setCellValue(t.uyumluluk7_28)
            row.createCell(24).setCellValue(t.cevreselEtki)
            row.createCell(25).setCellValue(t.cimentoTipi)
            row.createCell(26).setCellValue(t.kivamSinifi)
            row.createCell(27).setCellValue(t.mineralKatkiTipi)
            row.createCell(28).setCellValue(t.dmax)
            row.createCell(29).setCellValue(t.kimyasalKatkiTipi)
            row.createCell(30).setCellValue(t.klorurIcerigi)
            row.createCell(31).setCellValue(t.ilaveKatki)
            row.createCell(32).setCellValue(t.yogunluk)
            row.createCell(33).setCellValue(t.santiyeVarisSaati)
            row.createCell(34).setCellValue(t.bosaltmaBaslama)
            row.createCell(35).setCellValue(t.bosaltmaBitirme)
            row.createCell(36).setCellValue(t.teslimEden)
            row.createCell(37).setCellValue(t.teslimAlan)
            row.createCell(38).setCellValue(t.ureticiFirma)
            row.createCell(39).setCellValue(t.mersisNo)
            row.createCell(40).setCellValue(t.ticSicNo)
            row.createCell(41).setCellValue(t.ureticiTelefon)
            row.createCell(42).setCellValue(t.qrKodVerisi)
        }

        // Dynamic SUM formula on Column R (Beton Miktarı - index 17)
        if (tallies.isNotEmpty()) {
            val totalRowIdx = tallies.size + 1
            val totalRow = sheet.createRow(totalRowIdx)
            totalRow.createCell(16).setCellValue("TOPLAM MİKTAR (m³):")
            totalRow.createCell(17).cellFormula = "SUM(R2:R$totalRowIdx)"
        }

        headers.forEachIndexed { idx, title ->
            val widthChars = maxOf(title.length + 4, 16)
            sheet.setColumnWidth(idx, widthChars * 256)
        }

        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val fileName = "${filePrefix}_${System.currentTimeMillis()}.xlsx"
        val file = File(exportDir, fileName)

        FileOutputStream(file).use { out ->
            workbook.write(out)
        }
        workbook.close()

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        context.startActivity(
            Intent.createChooser(shareIntent, "Excel Olarak Dışa Aktar (.xlsx)")
        )
    }
}
