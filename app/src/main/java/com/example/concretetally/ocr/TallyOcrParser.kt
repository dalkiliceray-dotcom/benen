package com.example.concretetally.ocr

import android.graphics.Rect
import android.net.Uri
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageProxy
import com.example.concretetally.data.ConcreteTally
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONObject
import java.net.URLDecoder
import java.text.Normalizer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlin.math.abs
import kotlin.math.max

data class QrParsedResult(
    val rawQr: String = "",
    val irsaliyeNo: String = "",
    val betonMiktari: Double = 0.0,
    val betonSinifi: String = "",
    val duzenlemeTarihi: String = "",
    val uretimSaati: String = "",
    val mikserPlaka: String = "",
    val pompaPlaka: String = "",
    val musteriAdi: String = "",
    val santiyeAdi: String = "",
    val kivamSinifi: String = "",
    val dokumSekli: String = ""
)

sealed class AutoScanOutcome {
    data object NoTicketDetected : AutoScanOutcome()
    data class TicketDetected(
        val tally: ConcreteTally,
        val hasQr: Boolean,
        val dedupKey: String
    ) : AutoScanOutcome()
}

object TallyOcrParser {
    private val textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private val barcodeScanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE, Barcode.FORMAT_ALL_FORMATS)
            .build()
    )

    private data class SpatialBox(
        val text: String,
        val norm: String,
        val rect: Rect
    ) {
        val centerY: Int get() = rect.centerY()
        val height: Int get() = max(rect.height(), 1)
    }

    /**
     * Continuous real-time frame analyzer for Automatic Ticket / QR Detection & Save.
     * Runs both ML Kit QR Decoder and Spatial OCR on the frame, and returns TicketDetected
     * only when a valid QR code or a Beton Sevk Fişi with key fields is clearly visible.
     */
    @OptIn(ExperimentalGetImage::class)
    suspend fun analyzeFrameForAutoScan(imageProxy: ImageProxy): AutoScanOutcome {
        val mediaImage = imageProxy.image ?: run {
            imageProxy.close()
            return AutoScanOutcome.NoTicketDetected
        }

        val inputImage = InputImage.fromMediaImage(
            mediaImage,
            imageProxy.imageInfo.rotationDegrees
        )

        return try {
            // 1. Scan QR / Barcode
            val qrResult = runCatching {
                suspendCoroutine<QrParsedResult?> { cont ->
                    barcodeScanner.process(inputImage)
                        .addOnSuccessListener { barcodes ->
                            val raw = barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }?.rawValue
                            cont.resume(raw?.let { parseQrPayload(it) })
                        }
                        .addOnFailureListener { cont.resume(null) }
                }
            }.getOrNull()

            // 2. Run Spatial Layout OCR
            val visionText = runCatching {
                suspendCoroutine<Text> { cont ->
                    textRecognizer.process(inputImage)
                        .addOnSuccessListener { cont.resume(it) }
                        .addOnFailureListener { cont.resumeWithException(it) }
                }
            }.getOrNull()

            val ocrTally = visionText?.let { parseSpatialVisionText(it) } ?: ConcreteTally()
            val merged = if (qrResult != null && qrResult.rawQr.isNotBlank()) {
                applyQrToTally(ocrTally, qrResult)
            } else {
                ocrTally
            }

            val normFull = normalizeTurkish(merged.rawOcrText).uppercase()
            val hasQr = qrResult != null && qrResult.rawQr.isNotBlank()
            val hasTicketHeader = normFull.contains("BETON SEVK") ||
                normFull.contains("IRSALIYE NO") ||
                normFull.contains("BETON SINIFI") ||
                normFull.contains("BETON MIKTARI")

            val hasKeyData = merged.irsaliyeNo.isNotBlank() ||
                merged.betonMiktari > 0.0 ||
                (hasTicketHeader && merged.betonSinifi.isNotBlank())

            if (!hasQr && !(hasTicketHeader && hasKeyData)) {
                return AutoScanOutcome.NoTicketDetected
            }

            val dedupKey = when {
                merged.irsaliyeNo.isNotBlank() -> "IRS:${merged.irsaliyeNo.uppercase()}"
                merged.qrKodVerisi.isNotBlank() -> "QR:${merged.qrKodVerisi}"
                else -> "OCR:${merged.duzenlemeTarihi}_${merged.uretimSaati}_${merged.betonMiktari}_${merged.mikserPlaka}"
            }

            AutoScanOutcome.TicketDetected(
                tally = merged,
                hasQr = hasQr,
                dedupKey = dedupKey
            )
        } finally {
            imageProxy.close()
        }
    }

    /**
     * Manual high-resolution capture fallback combining QR + Spatial OCR.
     */
    @OptIn(ExperimentalGetImage::class)
    suspend fun scanImageProxy(imageProxy: ImageProxy): ConcreteTally {
        val mediaImage = imageProxy.image ?: run {
            imageProxy.close()
            return ConcreteTally()
        }

        val inputImage = InputImage.fromMediaImage(
            mediaImage,
            imageProxy.imageInfo.rotationDegrees
        )

        return try {
            val qrFromCapture = runCatching {
                suspendCoroutine<QrParsedResult?> { cont ->
                    barcodeScanner.process(inputImage)
                        .addOnSuccessListener { barcodes ->
                            val raw = barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }?.rawValue
                            cont.resume(raw?.let { parseQrPayload(it) })
                        }
                        .addOnFailureListener { cont.resume(null) }
                }
            }.getOrNull()

            val visionText = suspendCoroutine<Text> { continuation ->
                textRecognizer.process(inputImage)
                    .addOnSuccessListener { continuation.resume(it) }
                    .addOnFailureListener { continuation.resumeWithException(it) }
            }

            val ocrTally = parseSpatialVisionText(visionText)
            if (qrFromCapture != null && qrFromCapture.rawQr.isNotBlank()) {
                applyQrToTally(ocrTally, qrFromCapture)
            } else {
                ocrTally
            }
        } finally {
            imageProxy.close()
        }
    }

    fun applyQrToTally(base: ConcreteTally, qr: QrParsedResult): ConcreteTally {
        return base.copy(
            qrKodVerisi = qr.rawQr.ifBlank { base.qrKodVerisi },
            irsaliyeNo = qr.irsaliyeNo.ifBlank { base.irsaliyeNo },
            betonMiktari = if (qr.betonMiktari > 0.0) qr.betonMiktari else base.betonMiktari,
            betonSinifi = qr.betonSinifi.ifBlank { base.betonSinifi },
            betonKodu = qr.betonSinifi.ifBlank { base.betonKodu },
            duzenlemeTarihi = qr.duzenlemeTarihi.ifBlank { base.duzenlemeTarihi },
            fiiliSevkTarihi = qr.duzenlemeTarihi.ifBlank { base.fiiliSevkTarihi },
            uretimTarihi = qr.duzenlemeTarihi.ifBlank { base.uretimTarihi },
            uretimSaati = qr.uretimSaati.ifBlank { base.uretimSaati },
            mikserPlaka = qr.mikserPlaka.ifBlank { base.mikserPlaka },
            pompaPlaka = qr.pompaPlaka.ifBlank { base.pompaPlaka },
            musteriAdi = qr.musteriAdi.ifBlank { base.musteriAdi },
            santiyeAdi = qr.santiyeAdi.ifBlank { base.santiyeAdi },
            kivamSinifi = qr.kivamSinifi.ifBlank { base.kivamSinifi },
            dokumSekli = qr.dokumSekli.ifBlank { base.dokumSekli }
        )
    }

    /**
     * Parses Turkish Beton Sevk Fişi / e-İrsaliye QR payloads in JSON, URL, Key-Value, or Delimited formats.
     */
    fun parseQrPayload(rawQr: String): QrParsedResult {
        val trimmed = rawQr.trim()
        var irsaliyeNo = ""
        var betonMiktari = 0.0
        var betonSinifi = ""
        var tarih = ""
        var saat = ""
        var mikserPlaka = ""
        var pompaPlaka = ""
        var musteriAdi = ""
        var santiyeAdi = ""
        var kivamSinifi = ""
        var dokumSekli = ""

        fun assignKeyValue(rawKey: String, rawVal: String) {
            val k = normalizeTurkish(rawKey).lowercase().replace(Regex("""[^a-z0-9]"""), "")
            val v = rawVal.trim()
            if (v.isBlank()) return

            when {
                k in listOf("irsaliyeno", "no", "belgeno", "fisno", "sevkno", "irsaliye", "ticket", "waybill", "ettn") -> {
                    if (irsaliyeNo.isBlank() || k != "ettn") irsaliyeNo = v
                }
                k in listOf("betonmiktari", "miktar", "hacim", "m3", "volume", "qty", "sevkedilenmiktar") -> {
                    val parsed = v.replace(",", ".").replace(Regex("""[^0-9.]"""), "").toDoubleOrNull()
                    if (parsed != null && parsed > 0.0) betonMiktari = parsed
                }
                k in listOf("betonsinifi", "sinif", "betonkodu", "beton", "grade", "kalite") -> {
                    if (betonSinifi.isBlank()) betonSinifi = v
                }
                k in listOf("tarih", "duzenlemetarihi", "sevktarihi", "fiilisevktarihi", "uretimtarihi", "date") -> {
                    if (tarih.isBlank()) tarih = v
                }
                k in listOf("saat", "uretimsaati", "sevksaati", "time") -> {
                    if (saat.isBlank()) saat = v
                }
                k in listOf("mikserplaka", "plaka", "aracplaka", "arac", "mikser") -> {
                    if (mikserPlaka.isBlank()) mikserPlaka = v
                }
                k in listOf("pompaplaka", "pompa") -> {
                    if (pompaPlaka.isBlank()) pompaPlaka = v
                }
                k in listOf("musteri", "musteriadi", "alici", "firma") -> {
                    if (musteriAdi.isBlank()) musteriAdi = v
                }
                k in listOf("santiye", "santiyeadi", "proje") -> {
                    if (santiyeAdi.isBlank()) santiyeAdi = v
                }
                k in listOf("kivam", "kivamsinifi") -> {
                    if (kivamSinifi.isBlank()) kivamSinifi = v
                }
                k in listOf("dokumsekli", "dokum") -> {
                    if (dokumSekli.isBlank()) dokumSekli = v
                }
            }
        }

        // 1. JSON QR format
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            runCatching {
                val json = JSONObject(trimmed)
                val keys = json.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = json.optString(key, "")
                    assignKeyValue(key, value)
                }
            }
        }

        // 2. URL with query parameters
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            runCatching {
                val uri = Uri.parse(trimmed)
                for (param in uri.queryParameterNames) {
                    val value = uri.getQueryParameter(param).orEmpty()
                    assignKeyValue(param, value)
                }
                val lastSeg = uri.lastPathSegment.orEmpty()
                if (irsaliyeNo.isBlank() && lastSeg.matches(Regex("""^[A-Z0-9-]{4,16}$""", RegexOption.IGNORE_CASE))) {
                    irsaliyeNo = lastSeg
                }
            }
        }

        // 3. Delimited key=value or key:value pairs
        val tokens = trimmed.split(Regex("""[;|\n\r&]+""")).map { it.trim() }.filter { it.isNotEmpty() }
        for (token in tokens) {
            val kvMatch = Regex("""^([^=:]+)[=:](.+)$""").find(token)
            if (kvMatch != null) {
                val k = runCatching { URLDecoder.decode(kvMatch.groupValues[1], "UTF-8") }.getOrDefault(kvMatch.groupValues[1])
                val v = runCatching { URLDecoder.decode(kvMatch.groupValues[2], "UTF-8") }.getOrDefault(kvMatch.groupValues[2])
                assignKeyValue(k, v)
            }
        }

        // 4. Positional / Unlabeled delimited tokens
        if (irsaliyeNo.isBlank() || betonMiktari == 0.0) {
            val flatTokens = trimmed.split(Regex("""[;|,\s\n\r]+""")).map { it.trim() }.filter { it.isNotEmpty() }
            for (tok in flatTokens) {
                val normTok = normalizeTurkish(tok).uppercase()
                if (tarih.isBlank() && normTok.matches(Regex("""^\d{1,2}[./-]\d{1,2}[./-]\d{2,4}$"""))) {
                    tarih = tok
                    continue
                }
                if (saat.isBlank() && normTok.matches(Regex("""^\d{1,2}:\d{2}(:\d{2})?$"""))) {
                    saat = tok
                    continue
                }
                if (betonSinifi.isBlank() && normTok.matches(Regex("""^C\d{2}(/\d{2})?$"""))) {
                    betonSinifi = normTok
                    continue
                }
                val volUnitMatch = Regex("""^(\d{1,2}(?:[.,]\d{1,2})?)M3$""").find(normTok)
                if (betonMiktari == 0.0 && volUnitMatch != null) {
                    betonMiktari = volUnitMatch.groupValues[1].replace(",", ".").toDoubleOrNull() ?: 0.0
                    continue
                }
                if (irsaliyeNo.isBlank() && normTok.matches(Regex("""^(?:[A-Z]{0,3}\d{4,12})$"""))) {
                    irsaliyeNo = normTok
                    continue
                }
                if (betonMiktari == 0.0 && irsaliyeNo.isNotBlank() && normTok.matches(Regex("""^\d{1,2}(?:[.,]\d{1,2})?$"""))) {
                    val candidate = normTok.replace(",", ".").toDoubleOrNull()
                    if (candidate != null && candidate in 0.5..20.0) {
                        betonMiktari = candidate
                    }
                }
            }
        }

        if (mikserPlaka.isBlank()) {
            mikserPlaka = Regex("""\b(\d{2}\s*[A-Z]{1,3}\s*\d{2,4})\b""")
                .find(normalizeTurkish(trimmed).uppercase())?.groupValues?.get(1).orEmpty()
        }

        return QrParsedResult(
            rawQr = trimmed,
            irsaliyeNo = irsaliyeNo,
            betonMiktari = betonMiktari,
            betonSinifi = betonSinifi,
            duzenlemeTarihi = tarih,
            uretimSaati = saat,
            mikserPlaka = mikserPlaka,
            pompaPlaka = pompaPlaka,
            musteriAdi = musteriAdi,
            santiyeAdi = santiyeAdi,
            kivamSinifi = kivamSinifi,
            dokumSekli = dokumSekli
        )
    }

    private fun normalizeTurkish(input: String): String {
        val replaced = input
            .replace('İ', 'I')
            .replace('ı', 'i')
            .replace('Ş', 'S')
            .replace('ş', 's')
            .replace('Ğ', 'G')
            .replace('ğ', 'g')
            .replace('Ü', 'U')
            .replace('ü', 'u')
            .replace('Ö', 'O')
            .replace('ö', 'o')
            .replace('Ç', 'C')
            .replace('ç', 'c')
        return Normalizer.normalize(replaced, Normalizer.Form.NFD)
            .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
    }

    fun parseSpatialVisionText(visionText: Text): ConcreteTally {
        val rawFull = visionText.text
        val normFull = normalizeTurkish(rawFull)

        val boxes = mutableListOf<SpatialBox>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val rect = line.boundingBox ?: continue
                val txt = line.text.trim()
                if (txt.isNotEmpty()) {
                    boxes.add(SpatialBox(text = txt, norm = normalizeTurkish(txt), rect = rect))
                }
            }
        }

        val sortedBoxes = boxes.sortedWith(compareBy({ it.rect.top / 15 }, { it.rect.left }))

        fun findValueForLabel(vararg labelPatterns: String, allowBelow: Boolean = false): String {
            for (pattern in labelPatterns) {
                val labelRegex = Regex("""(?i)^(?:$pattern)\b""")
                val inlineRegex = Regex("""(?i)(?:$pattern)\s*[:\-]\s*(.+)$""")

                for (box in sortedBoxes) {
                    val inlineMatch = inlineRegex.find(box.norm)
                    if (inlineMatch != null) {
                        val candidate = inlineMatch.groupValues[1].trim()
                        if (candidate.isNotBlank() && !isKnownLabel(candidate)) {
                            return candidate
                        }
                    }
                }

                val labelBox = sortedBoxes.firstOrNull { labelRegex.containsMatchIn(it.norm) }
                if (labelBox != null) {
                    val trailingText = labelBox.text.replace(Regex("""(?i)^(?:$pattern)\s*[:\-]?\s*"""), "").trim()
                    if (trailingText.isNotBlank() && trailingText != labelBox.text && !isKnownLabel(trailingText)) {
                        return trailingText
                    }

                    val yTolerance = max(labelBox.height * 0.85, 18.0)
                    val rightNeighbor = sortedBoxes
                        .filter { other ->
                            other !== labelBox &&
                                abs(other.centerY - labelBox.centerY) <= yTolerance &&
                                other.rect.left >= labelBox.rect.right - 20
                        }
                        .minByOrNull { it.rect.left - labelBox.rect.right }

                    if (rightNeighbor != null && !isKnownLabel(rightNeighbor.text)) {
                        return rightNeighbor.text.removePrefix(":").removePrefix("-").trim()
                    }

                    if (allowBelow) {
                        val belowNeighbor = sortedBoxes
                            .filter { other ->
                                other !== labelBox &&
                                    other.rect.top >= labelBox.rect.bottom - 8 &&
                                    (other.rect.top - labelBox.rect.bottom) <= labelBox.height * 2.5 &&
                                    other.rect.centerX() in (labelBox.rect.left - 40)..(labelBox.rect.right + 80)
                            }
                            .minByOrNull { it.rect.top - labelBox.rect.bottom }

                        if (belowNeighbor != null && !isKnownLabel(belowNeighbor.text)) {
                            return belowNeighbor.text.trim()
                        }
                    }
                }
            }
            return ""
        }

        val lines = rawFull.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val ureticiFirma = lines.firstOrNull {
            val n = normalizeTurkish(it).uppercase()
            n.contains("HAZIR BETON") || (n.contains("BETON") && (n.contains("A.S") || n.contains("LTD")))
        } ?: ""

        val mersisNo = Regex("""(?i)mersis\s*no\s*[:\-]?\s*([0-9\s]{8,25})""")
            .find(normFull)?.groupValues?.get(1)?.trim().orEmpty()
        val ticSicNo = Regex("""(?i)tic\.?\s*sic\.?\s*no\s*[:\-]?\s*([0-9A-Z\-]{3,15})""")
            .find(normFull)?.groupValues?.get(1)?.trim().orEmpty()
        val ureticiTel = Regex("""(?i)(?:tlf|tel)\s*[:\-]?\s*([0-9\s()+\-]{7,18})""")
            .find(normFull)?.groupValues?.get(1)?.trim().orEmpty()

        val irsaliyeNo = findValueForLabel("""irsaliye\s*no""")
            .replace(Regex("""[^A-Za-z0-9\-]"""), "")

        val duzenlemeTarihi = findValueForLabel("""duzenleme\s*tarihi""")
        val fiiliSevkTarihi = findValueForLabel("""fiili\s*sevk\s*tarihi""").ifBlank { duzenlemeTarihi }
        val uretimTarihi = findValueForLabel("""uretim\s*tarihi""").ifBlank { duzenlemeTarihi }
        val uretimSaati = findValueForLabel("""uretim\s*saati""")
            .ifBlank { Regex("""\b(\d{1,2}:\d{2}:\d{2})\b""").find(normFull)?.groupValues?.get(1).orEmpty() }

        val musteriAdi = findValueForLabel("""musteri\s*adi""")
        val musteriAdres = findValueForLabel("""musteri\s*adres""")
        val vergiDairesi = findValueForLabel("""vergi\s*dairesi""")
        val vergiNo = findValueForLabel("""vergi\s*no""")
        val santiyeAdi = findValueForLabel("""santiye\s*adi""")
        val santiyeAdres = findValueForLabel("""santiye\s*adres""")

        val betonSinifi = findValueForLabel("""beton\s*sinifi""")
            .ifBlank { Regex("""\b(C\d{2}(?:/\d{2})?)\b""").find(normFull)?.groupValues?.get(1).orEmpty() }
        val betonKodu = findValueForLabel("""beton\s*kodu""")
        val dokumSekli = findValueForLabel("""dokum\s*sekli""")

        val miktarRaw = findValueForLabel("""beton\s*miktari""")
            .replace(",", ".")
            .replace(Regex("""[^0-9.]"""), "")
        val betonMiktari = miktarRaw.toDoubleOrNull() ?: 0.0

        val basincDayanimi = findValueForLabel("""b\.?\s*dayanim""")
        val uyumluluk7_28 = findValueForLabel("""7/28\s*uyumlu""")
        val cevreselEtki = findValueForLabel("""cevresel\s*etki""")
        val cimentoTipi = findValueForLabel("""cimento\s*tipi""")
        val kivamSinifi = findValueForLabel("""kivam\s*sinifi""")
        val mineralKatkiTipi = findValueForLabel("""m\.?\s*katki\s*tipi""")
        val dmax = findValueForLabel("""dmax""")
        val kimyasalKatkiTipi = findValueForLabel("""k\.?\s*katki\s*tipi""")
        val klorurIcerigi = findValueForLabel("""klorur\s*icerigi""")
        val ilaveKatki = findValueForLabel("""ilave\s*katki""")
        val yogunluk = findValueForLabel("""yogunluk""")

        val pompaPlaka = findValueForLabel("""pompa\s*plaka""")
        val pompaSoforu = findValueForLabel("""pompa\s*soforu""")
        val mikserPlaka = findValueForLabel("""mikser\s*plaka""")
            .ifBlank { Regex("""\b(\d{2}\s+[A-Z]{1,3}\s+\d{2,4})\b""").find(normFull)?.groupValues?.get(1).orEmpty() }
        val mikserSoforu = findValueForLabel("""mikser\s*soforu""")

        val santiyeVarisSaati = findValueForLabel("""santiye\s*varis\s*saati""", allowBelow = true)
        val bosaltmaBaslama = findValueForLabel("""bosaltma\s*baslama""", allowBelow = true)
        val bosaltmaBitirme = findValueForLabel("""bosaltma\s*bitirme""", allowBelow = true)
        val teslimEden = findValueForLabel("""teslim\s*eden""", allowBelow = true)
        val teslimAlan = findValueForLabel("""teslim\s*alan""", allowBelow = true)

        return ConcreteTally(
            ureticiFirma = ureticiFirma,
            ureticiAdres = "",
            mersisNo = mersisNo,
            ticSicNo = ticSicNo,
            ureticiVergiInfo = "",
            ureticiTelefon = ureticiTel,
            irsaliyeNo = irsaliyeNo,
            duzenlemeTarihi = duzenlemeTarihi,
            fiiliSevkTarihi = fiiliSevkTarihi,
            uretimTarihi = uretimTarihi,
            uretimSaati = uretimSaati,
            musteriAdi = musteriAdi,
            musteriAdres = musteriAdres,
            vergiDairesi = vergiDairesi,
            vergiNo = vergiNo,
            santiyeAdi = santiyeAdi,
            santiyeAdres = santiyeAdres,
            betonSinifi = betonSinifi,
            betonKodu = betonKodu,
            dokumSekli = dokumSekli,
            betonMiktari = betonMiktari,
            basincDayanimi = basincDayanimi,
            uyumluluk7_28 = uyumluluk7_28,
            cevreselEtki = cevreselEtki,
            cimentoTipi = cimentoTipi,
            kivamSinifi = kivamSinifi,
            mineralKatkiTipi = mineralKatkiTipi,
            dmax = dmax,
            kimyasalKatkiTipi = kimyasalKatkiTipi,
            klorurIcerigi = klorurIcerigi,
            ilaveKatki = ilaveKatki,
            yogunluk = yogunluk,
            pompaPlaka = pompaPlaka,
            pompaSoforu = pompaSoforu,
            mikserPlaka = mikserPlaka,
            mikserSoforu = mikserSoforu,
            santiyeVarisSaati = santiyeVarisSaati,
            bosaltmaBaslama = bosaltmaBaslama,
            bosaltmaBitirme = bosaltmaBitirme,
            teslimEden = teslimEden,
            teslimAlan = teslimAlan,
            rawOcrText = rawFull
        )
    }

    private fun isKnownLabel(text: String): Boolean {
        val n = normalizeTurkish(text).uppercase().removePrefix(":").trim()
        val labels = listOf(
            "IRSALIYE NO", "DUZENLEME TARIHI", "FIILI SEVK", "URETIM SAATI", "URETIM TARIHI",
            "MUSTERI ADI", "MUSTERI ADRES", "VERGI DAIRESI", "VERGI NO", "SANTIYE ADI",
            "SANTIYE ADRES", "BETON SINIFI", "BETON KODU", "DOKUM SEKLI", "BETON MIKTARI",
            "POMPA PLAKA", "POMPA SOFORU", "MIKSER PLAKA", "MIKSER SOFORU", "B. DAYANIM",
            "B DAYANIM", "7/28 UYUMLU", "CEVRESEL ETKI", "CIMENTO TIPI", "KIVAM SINIFI",
            "M. KATKI", "M KATKI", "DMAX", "K. KATKI", "K KATKI", "KLORUR ICERIGI",
            "ILAVE KATKI", "YOGUNLUK", "SANTIYE VARIS", "BOSALTMA BASLAMA",
            "BOSALTMA BITIRME", "TESLIM EDEN", "TESLIM ALAN", "BETON SEVK FISI"
        )
        return labels.any { n.startsWith(it) }
    }
}
