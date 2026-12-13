package app.viaggi

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import android.util.Size
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.util.concurrent.Executors

/**
 * Il viaggio da un telefono all'altro, senza internet: [show] disegna il QR del viaggio (e lo manda anche per
 * messaggio), [scan] apre la fotocamera e lo legge.
 */
class QrActivity : ComponentActivity() {

    companion object {
        const val REQUEST_SCAN = 21
        const val EXTRA_CODE = "codice"
        private const val EXTRA_TRIP = "viaggio"
        private const val EXTRA_FULL = "completo"

        fun show(activity: Activity, trip: Trip) {
            activity.startActivity(Intent(activity, QrActivity::class.java).putExtra(EXTRA_TRIP, trip.id))
        }

        fun scan(activity: Activity) {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(Intent(activity, QrActivity::class.java), REQUEST_SCAN)
        }

        /** Il QR come immagine (nero su bianco), [size] pixel per lato. */
        fun bitmap(code: String, size: Int): Bitmap {
            val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 2)
            val matrix = QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, size, size, hints)
            val pixels = IntArray(matrix.width * matrix.height)
            for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
                pixels[y * matrix.width + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
            }
            return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
        }
    }

    private lateinit var ui: Ui
    private val analyzer = Executors.newSingleThreadExecutor()
    private val reader = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true))
    }
    @Volatile private var done = false
    private lateinit var status: android.widget.TextView

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startCamera() else status.text = "Senza il permesso della fotocamera non posso leggere il QR: usa «Incolla il codice»."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        val tripId = intent.getStringExtra(EXTRA_TRIP)
        if (tripId != null) showTrip(tripId) else scanner()
    }

    // ---- mostrare

    private fun showTrip(id: String) {
        val trip = Store.get(this).trip(id) ?: return finish()
        val full = Share.encode(trip)
        // con la cassetta basta l'invito: un QR piccolo (il resto l'altro telefono lo prende dal NAS)
        val useInvite = trip.sync.isNotEmpty() && !intent.getBooleanExtra(EXTRA_FULL, false)
        val code = if (useInvite) Share.invite(trip) else full
        val page = ui.page("Passa il viaggio", trip.name.ifEmpty { "Viaggio" } + " · " + Dates.range(trip.start, trip.end))
        val card = ui.card(page.body)
        card.gravity = Gravity.CENTER_HORIZONTAL
        if (Share.fitsQr(code)) {
            card.addView(ui.text("Sull'altro telefono: apri Viaggi › menu › Ricevi un viaggio › Inquadra il QR.", 15f), ui.lp())
            val side = minOf(resources.displayMetrics.widthPixels - ui.dp(64), ui.dp(340))
            val image = ImageView(this).apply {
                setImageBitmap(bitmap(code, side))
                setBackgroundColor(Color.WHITE)
            }
            card.addView(image, LinearLayout.LayoutParams(side, side).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = ui.dp(14)
                bottomMargin = ui.dp(10)
            })
            // lo schermo al massimo: il QR si legge meglio
            window.attributes = window.attributes.apply { screenBrightness = 1f }
            if (useInvite) {
                card.addView(ui.text("Il QR porta solo la chiave: il resto l'altro telefono lo prende dalla cassetta, " +
                    "quindi gli serve internet.", 13f, ui.color(R.color.muted)).apply { gravity = Gravity.CENTER }, ui.lp(bottom = 6))
                val more = ui.text("Niente internet? Mostra il QR completo", 14f, ui.color(R.color.accent_text), bold = true).apply {
                    gravity = Gravity.CENTER
                    setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
                    setOnClickListener {
                        startActivity(Intent(this@QrActivity, QrActivity::class.java).putExtra(EXTRA_TRIP, id).putExtra(EXTRA_FULL, true))
                    }
                }
                ui.touchable(more, 12)
                card.addView(more, ui.lp(bottom = 4))
            }
        } else {
            card.addView(ui.text("Il viaggio è troppo lungo per un QR (tante tappe e note): mandalo per messaggio.", 15f),
                ui.lp(bottom = 6))
        }
        val other = ui.card(page.body, "Oppure per messaggio")
        other.addView(ui.text("Manda il codice su WhatsApp, SMS o email. Chi lo riceve lo copia e apre Viaggi › menu › " +
            "Ricevi un viaggio › Incolla il codice (oppure «Condividi» › Viaggi).", 14f, ui.color(R.color.muted)), ui.lp())
        other.addView(ui.button("Manda per messaggio") {
            val text = "Viaggio «${trip.name}» (${Dates.range(trip.start, trip.end)}) per l'app Viaggi: copia questo " +
                "messaggio e apri Viaggi › menu › Ricevi un viaggio › Incolla il codice.\n\n$full"
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }, "Manda il viaggio"))
        }, ui.lp(top = 12, bottom = 6))
        page.body.addView(ui.text("Passano date, alloggio, voli, programma, stelle e luoghi aggiunti. I luoghi visti " +
            "restano di ciascuno.", 12.5f, ui.color(R.color.muted)), ui.lp(top = 4).apply { leftMargin = ui.dp(4) })
    }

    // ---- leggere

    private lateinit var preview: PreviewView

    private fun scanner() {
        ui.edgeToEdge()
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this)
        root.addView(preview, FrameLayout.LayoutParams(ui.match, ui.match))
        val frame = android.view.View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setStroke(ui.dp(3), ui.color(R.color.accent))
                cornerRadius = ui.dpf(24f)
            }
        }
        root.addView(frame, FrameLayout.LayoutParams(ui.dp(260), ui.dp(260), Gravity.CENTER))
        val top = ui.row()
        top.addView(ui.iconButton(R.drawable.ic_back, Color.WHITE, 0x66000000) { finish() })
        root.addView(top, FrameLayout.LayoutParams(ui.match, ui.wrap, Gravity.TOP))
        status = ui.text("Inquadra il QR del viaggio sull'altro telefono.", 16f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            setPadding(ui.dp(20), ui.dp(14), ui.dp(20), ui.dp(14))
            background = ui.rounded(0x99000000.toInt(), 16)
        }
        root.addView(status, FrameLayout.LayoutParams(ui.match, ui.wrap, Gravity.BOTTOM))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { _, insets ->
            val (statusBar, navBar) = ui.bars(insets)
            top.setPadding(ui.dp(12), statusBar + ui.dp(8), ui.dp(12), 0)
            (status.layoutParams as FrameLayout.LayoutParams).setMargins(ui.dp(16), 0, ui.dp(16), navBar + ui.dp(24))
            status.requestLayout()
            insets
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else askCamera.launch(Manifest.permission.CAMERA)
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val previewUse = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
            // in alta risoluzione: un QR fitto (un viaggio lungo) a 640×480 non si legge
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(
                    ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(analyzer) { analyze(it) }
            runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, previewUse, analysis)
            }.onFailure { status.text = "Non riesco ad aprire la fotocamera: usa «Incolla il codice»." }
        }, ContextCompat.getMainExecutor(this))
    }

    /** Il QR dal fotogramma: basta la luminosità (piano Y), lo legge ZXing. */
    private fun analyze(proxy: ImageProxy) {
        try {
            if (done) return
            val plane = proxy.planes[0]
            val buffer = plane.buffer
            val stride = plane.rowStride
            val data = ByteArray(stride * proxy.height)
            buffer.rewind()
            buffer.get(data, 0, minOf(buffer.remaining(), data.size))
            val source = PlanarYUVLuminanceSource(data, stride, proxy.height, 0, 0, proxy.width, proxy.height, false)
            val text = runCatching { reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text }.getOrNull()
            reader.reset()
            if (text == null) return
            if (!text.startsWith(Share.PREFIX)) {
                runOnUiThread { status.text = "Questo QR non è di un viaggio: inquadra quello di Viaggi sull'altro telefono." }
                return
            }
            done = true
            runOnUiThread { found(text) }
        } finally {
            proxy.close()
        }
    }

    private fun found(code: String) {
        @Suppress("DEPRECATION")
        (getSystemService(VIBRATOR_SERVICE) as? Vibrator)?.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
        setResult(RESULT_OK, Intent().putExtra(EXTRA_CODE, code))
        finish()
    }

    override fun onDestroy() {
        analyzer.shutdown()
        super.onDestroy()
    }
}
