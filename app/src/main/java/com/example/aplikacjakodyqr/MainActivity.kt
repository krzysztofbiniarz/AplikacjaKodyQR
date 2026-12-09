package com.example.aplikacjakodyqr

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as BitmapCanvas
import android.graphics.Color as BitmapColor
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.example.aplikacjakodyqr.ui.theme.AplikacjaKodyQRTheme
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import zxingcpp.BarcodeReader
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AplikacjaKodyQRTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { insets ->
                    QrReaderScreen(Modifier.padding(insets))
                }
            }
        }
    }
}

private enum class ScanMode(val title: String) {
    REFERENCE("Odczyt wzorcowy"),
    MANUAL("Zasłonięcie ręczne"),
    DIGITAL("Zasłonięcie cyfrowe"),
}

@Composable
private fun QrReaderScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(ScanMode.REFERENCE) }
    var referenceImage by remember { mutableStateOf<Bitmap?>(null) }
    var reference by remember { mutableStateOf<BarcodeReader.Result?>(null) }
    var manualResult by remember { mutableStateOf<String?>(null) }
    var digitalResult by remember { mutableStateOf<String?>(null) }
    var source by remember { mutableStateOf<Uri?>(null) }
    var attempt by remember { mutableStateOf(0) }
    var results by remember { mutableStateOf(emptyList<BarcodeReader.Result>()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var pendingPhoto by rememberSaveable { mutableStateOf<String?>(null) }
    val photoFile = remember { File(context.cacheDir, "qr_photos/capture.jpg") }

    val chooseImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            source = uri
            attempt++
        }
    }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success) {
            source = pendingPhoto?.let(Uri::parse)
            attempt++
        }
        pendingPhoto = null
    }

    LaunchedEffect(attempt) {
        val uri = source ?: return@LaunchedEffect
        loading = true
        results = emptyList()
        message = null
        try {
            val scanMode = mode
            val (bitmap, decoded) = withContext(Dispatchers.IO) {
                val bitmap = loadImage(context.contentResolver, uri)
                bitmap to readQrCodes(bitmap)
            }
            if (scanMode == ScanMode.MANUAL) {
                bitmap.recycle()
                manualResult = reference?.let { compareRead(it, decoded) }
            } else {
                results = decoded
                reference = decoded.singleOrNull()
                referenceImage = bitmap.takeIf { reference != null }
                if (referenceImage == null) bitmap.recycle()
                manualResult = null
                digitalResult = null
                message = when {
                    decoded.isEmpty() -> "Nie udało się odczytać kodu QR z tego obrazu."
                    decoded.size > 1 -> "Aby wykonać test zasłonięcia, użyj obrazu z jednym kodem."
                    else -> null
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: IOException) {
            message = "Nie udało się otworzyć obrazu."
        } catch (_: SecurityException) {
            message = "Brak dostępu do wybranego obrazu."
        } catch (_: LinkageError) {
            message = "Dekoder QR jest niedostępny na tym urządzeniu."
        } finally {
            loading = false
        }
    }

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Tester kodów QR", style = MaterialTheme.typography.headlineMedium)
        Text(mode.title, style = MaterialTheme.typography.titleLarge)
        if (mode == ScanMode.REFERENCE) {
            Text("Wczytaj jeden kod bez zasłonięcia, aby ustalić wynik wzorcowy.")
        } else {
            reference?.let {
                Text("Wzorzec: ${formatName(it.format)}, korekcja ${it.ecLevel ?: "brak danych"}")
            }
            OutlinedButton(enabled = !loading, onClick = {
                mode = ScanMode.REFERENCE
                message = null
                reference?.let { results = listOf(it) }
            }) { Text("Wróć do wzorca") }
        }
        if (mode != ScanMode.DIGITAL) {
            if (mode == ScanMode.MANUAL) Text("Zasłoń fragment tego samego kodu i zrób zdjęcie lub wybierz obraz próby.")
            Button(
                enabled = !loading,
                onClick = {
                    try {
                        photoFile.parentFile?.mkdirs()
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.photos", photoFile)
                        pendingPhoto = uri.toString()
                        takePhoto.launch(uri)
                    } catch (_: android.content.ActivityNotFoundException) {
                        pendingPhoto = null
                        message = "Na tym urządzeniu nie ma dostępnej aplikacji aparatu."
                    }
                },
            ) {
                Text("Zrób zdjęcie kodu")
            }
            OutlinedButton(enabled = !loading, onClick = { chooseImage.launch("image/*") }) {
                Text("Wybierz obraz")
            }
        }
        if (loading) Text("Odczytywanie obrazu…")
        message?.let { Text(it) }
        if (mode == ScanMode.MANUAL) manualResult?.let { Text(it) }
        val original = reference
        val image = referenceImage
        if (mode == ScanMode.DIGITAL && original != null && image != null) {
            DigitalMaskControls(image, loading, digitalResult, onMaskChanged = { digitalResult = null }) { mask ->
                loading = true
                digitalResult = null
                message = null
                scope.launch {
                    try {
                        val decoded = withContext(Dispatchers.Default) { readMaskedImage(image, mask) }
                        digitalResult = compareRead(original, decoded)
                    } catch (_: IOException) {
                        message = "Nie udało się przygotować obrazu z maską."
                    } catch (_: LinkageError) {
                        message = "Dekoder QR jest niedostępny na tym urządzeniu."
                    } finally {
                        loading = false
                    }
                }
            }
        }
        if (mode == ScanMode.REFERENCE && original != null) {
            OutlinedButton(enabled = !loading, onClick = {
                manualResult = null
                mode = ScanMode.MANUAL
            }) {
                Text("Test zasłonięcia ręcznego")
            }
            OutlinedButton(enabled = !loading, onClick = {
                digitalResult = null
                mode = ScanMode.DIGITAL
            }) {
                Text("Test zasłonięcia cyfrowego")
            }
        }
        if (mode == ScanMode.REFERENCE) results.forEach { result ->
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(formatName(result.format), style = MaterialTheme.typography.titleLarge)
                    Text("Poziom korekcji: ${result.ecLevel?.takeIf { it.isNotBlank() } ?: "brak danych"}")
                    SelectionContainer {
                        Text(result.text?.takeIf { it.isNotEmpty() } ?: "Brak treści tekstowej")
                    }
                }
            }
        }
    }
}

private fun loadImage(resolver: ContentResolver, uri: Uri): Bitmap {
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, size) }
    if (size.outWidth <= 0 || size.outHeight <= 0) throw IOException("Invalid image")

    val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
    while (maxOf(size.outWidth, size.outHeight) / options.inSampleSize.coerceAtLeast(1) > 4096) {
        options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
    }
    return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IOException("Invalid image")
}

private fun readQrCodes(bitmap: Bitmap): List<BarcodeReader.Result> {
    val reader = BarcodeReader(
        BarcodeReader.Options(
            formats = setOf(
                BarcodeReader.Format.QR_CODE,
                BarcodeReader.Format.MICRO_QR_CODE,
                BarcodeReader.Format.RMQR_CODE,
            ),
            tryHarder = true,
            tryRotate = true,
            tryInvert = true,
            tryDownscale = true,
        ),
    )
    val results = reader.read(bitmap)
    return if (results.isNotEmpty()) results else readRmqrFallback(reader, bitmap)
}

private fun readRmqrFallback(reader: BarcodeReader, bitmap: Bitmap): List<BarcodeReader.Result> {
    reader.options.formats = setOf(BarcodeReader.Format.RMQR_CODE)
    reader.options.isPure = true
    val pureResults = reader.read(bitmap)
    if (pureResults.isNotEmpty()) return pureResults

    // Small exported symbols can be missed by the regular detector.
    if (maxOf(bitmap.width, bitmap.height) > 512) return emptyList()
    reader.options.isPure = false
    reader.options.tryDownscale = false
    val enlarged = Bitmap.createScaledBitmap(bitmap, bitmap.width * 4, bitmap.height * 4, false)
    return try {
        reader.read(enlarged)
    } finally {
        enlarged.recycle()
    }
}

private fun formatName(format: BarcodeReader.Format): String = when (format) {
    BarcodeReader.Format.QR_CODE -> "QR Code"
    BarcodeReader.Format.MICRO_QR_CODE -> "Micro QR"
    BarcodeReader.Format.RMQR_CODE -> "rMQR"
    else -> format.name
}

private fun compareRead(
    reference: BarcodeReader.Result,
    decoded: List<BarcodeReader.Result>,
): String {
    val match = decoded.any { result ->
        val referenceBytes = reference.bytes
        val samePayload = if (referenceBytes != null) {
            result.bytes?.contentEquals(referenceBytes) == true
        } else {
            reference.text != null && result.text == reference.text
        }
        result.format == reference.format && samePayload
    }
    return when {
        match -> "Odczyt poprawny. Treść zgadza się ze wzorcem."
        decoded.isEmpty() -> "Nie udało się odczytać zasłoniętego kodu."
        else -> "Odczytano kod, ale wynik różni się od wzorca."
    }
}

private fun readMaskedImage(image: Bitmap, mask: Rect): List<BarcodeReader.Result> {
    val copy = image.copy(Bitmap.Config.ARGB_8888, true)
        ?: throw IOException("Cannot copy reference image")
    try {
        BitmapCanvas(copy).drawRect(mask, Paint().apply { color = BitmapColor.WHITE })
        return readQrCodes(copy)
    } finally {
        copy.recycle()
    }
}

@Composable
private fun DigitalMaskControls(
    image: Bitmap,
    loading: Boolean,
    result: String?,
    onMaskChanged: () -> Unit,
    onTest: (Rect) -> Unit,
) {
    var width by remember(image) { mutableStateOf(0.3f) }
    var height by remember(image) { mutableStateOf(0.3f) }
    var horizontal by remember(image) { mutableStateOf(0.5f) }
    var vertical by remember(image) { mutableStateOf(0.5f) }
    val preview = remember(image) { image.asImageBitmap() }

    val maskWidth = (width * image.width).roundToInt().coerceIn(1, image.width)
    val maskHeight = (height * image.height).roundToInt().coerceIn(1, image.height)
    val left = (horizontal * (image.width - maskWidth)).roundToInt()
    val top = (vertical * (image.height - maskHeight)).roundToInt()
    val mask = Rect(left, top, left + maskWidth, top + maskHeight)
    val percent = 100.0 * mask.width() / image.width * mask.height() / image.height

    Box(Modifier.fillMaxWidth().aspectRatio(image.width.toFloat() / image.height)) {
        Image(
            bitmap = preview,
            contentDescription = "Kod wzorcowy z białą maską",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )
        Canvas(Modifier.fillMaxSize()) {
            val scaleX = size.width / image.width
            val scaleY = size.height / image.height
            val origin = Offset(mask.left * scaleX, mask.top * scaleY)
            val extent = Size(mask.width() * scaleX, mask.height() * scaleY)
            drawRect(Color.White, origin, extent)
            drawRect(
                color = Color.Blue,
                topLeft = origin,
                size = extent,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()),
            )
        }
    }

    Text("Zasłonięta powierzchnia obrazu: %.1f%%".format(percent))
    MaskSlider("Szerokość maski", width, 0.05f..1f, !loading) {
        width = it
        onMaskChanged()
    }
    MaskSlider("Wysokość maski", height, 0.05f..1f, !loading) {
        height = it
        onMaskChanged()
    }
    MaskSlider("Położenie w poziomie", horizontal, 0f..1f, !loading) {
        horizontal = it
        onMaskChanged()
    }
    MaskSlider("Położenie w pionie", vertical, 0f..1f, !loading) {
        vertical = it
        onMaskChanged()
    }
    Button(enabled = !loading, onClick = { onTest(mask) }) {
        Text("Sprawdź odczyt z maską")
    }
    result?.let { Text(it) }
}

@Composable
private fun MaskSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
) {
    Column {
        Text(label)
        Slider(value = value, onValueChange = onValueChange, valueRange = range, enabled = enabled)
    }
}
