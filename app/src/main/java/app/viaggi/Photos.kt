package app.viaggi

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Le foto dei luoghi: una per luogo, da Wikimedia Commons, per farsi un'idea di com'è. Si scaricano con la guida
 * (guide/<città>/foto/ su GitHub) e poi si vedono senza internet.
 */
object Photos {
    /** I luoghi di cui si è già provato a prendere la foto da qui (una volta per volta che si apre l'app). */
    private val tried = HashSet<String>()

    /**
     * Scarica le foto della guida [guideId] che non sono ancora sul telefono, quattro alla volta. [step] riceve quante
     * ne sono arrivate e quante sono. Restituisce quante non è riuscito a scaricare.
     */
    fun download(store: Store, guideId: String, cancelled: () -> Boolean, step: (Int, Int) -> Unit): Int {
        val guide = store.guide(guideId) ?: return 0
        val missing = store.missingPhotos(guide)
        val failed = AtomicInteger()
        if (missing.isNotEmpty()) {
            val done = AtomicInteger()
            val pool = Executors.newFixedThreadPool(4)
            missing.forEach { place ->
                pool.execute {
                    val target = store.photoFile(guideId, place)!!
                    if (cancelled() || Net.download(Net.photoUrl(guideId, place.id), target, cancelled) { _, _ -> } != null) {
                        failed.incrementAndGet()
                    }
                    step(done.incrementAndGet(), missing.size)
                }
            }
            pool.shutdown()
            pool.awaitTermination(10, TimeUnit.MINUTES)
        }
        store.cleanPhotos(guide)
        return failed.get()
    }

    /** Le foto piccole degli elenchi già pronte, fino a 8 MB. */
    private val thumbs = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val loader = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** La foto piccola (circa [px] pixel) in [view], preparata fuori dal thread principale. */
    fun thumb(view: ImageView, file: File, px: Int) {
        val key = file.path
        view.tag = key
        thumbs.get(key)?.let {
            view.setImageBitmap(it)
            return
        }
        loader.execute {
            val bitmap = load(file, px) ?: return@execute
            thumbs.put(key, bitmap)
            main.post { if (view.tag == key) view.setImageBitmap(bitmap) }
        }
    }

    /** La foto ridotta a circa [width] pixel di larghezza (per non tenere in memoria più del necessario). */
    private fun load(file: File, width: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= width) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /**
     * La foto in cima alla scheda del luogo, con didascalia e autore. Se non è sul telefono prova a scaricarla (serve
     * internet) e, quando arriva, chiama [loaded].
     */
    fun show(activity: Activity, ui: Ui, parent: LinearLayout, guideId: String, place: Place, loaded: () -> Unit) {
        val photo = place.photo ?: return
        val store = Store.get(activity)
        val file = store.photoFile(guideId, place) ?: return
        if (file.length() == 0L) {
            fetch(activity, store, guideId, place, file, loaded)
            return
        }
        val width = activity.resources.displayMetrics.widthPixels - ui.dp(32)
        val bitmap = load(file, width) ?: return
        val card = ui.column().apply {
            background = ui.rounded(ui.color(R.color.card), 20)
            elevation = ui.dpf(1f)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }
        // né troppo bassa (i panorami) né troppo alta (la Tour Eiffel): il resto si vede toccandola
        val ratio = (bitmap.height.toFloat() / bitmap.width).coerceIn(0.5f, 0.9f)
        card.addView(ImageView(activity).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = place.name
            setOnClickListener { full(activity, file, place) }
        }, ui.lp(height = (width * ratio).toInt()))
        val texts = ui.column().apply { setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(10)) }
        if (photo.caption.isNotEmpty()) texts.addView(ui.text(photo.caption, 14f), ui.lp(bottom = 4))
        texts.addView(ui.text(photo.credit, 11.5f, ui.color(R.color.muted)).apply {
            setOnClickListener { runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(photo.page))) } }
        }, ui.lp())
        card.addView(texts, ui.lp())
        parent.addView(card, ui.lp(bottom = 12))
    }

    private fun fetch(activity: Activity, store: Store, guideId: String, place: Place, file: File, loaded: () -> Unit) {
        synchronized(tried) { if (!tried.add("$guideId/${place.id}")) return }
        Thread {
            val ok = Net.download(Net.photoUrl(guideId, place.id), file, { false }) { _, _ -> } == null
            if (ok) activity.runOnUiThread { if (!activity.isFinishing && !activity.isDestroyed) loaded() }
        }.start()
    }

    /** La foto intera, su fondo nero; un tocco la chiude. */
    private fun full(activity: Activity, file: File, place: Place) {
        val ui = Ui(activity)
        val photo = place.photo ?: return
        val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val box = FrameLayout(activity).apply { setBackgroundColor(Color.BLACK) }
        box.addView(ImageView(activity).apply {
            setImageBitmap(load(file, activity.resources.displayMetrics.widthPixels) ?: return)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = place.name
        }, FrameLayout.LayoutParams(ui.match, ui.match))
        val texts = ui.column().apply {
            setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(28))
            setBackgroundColor(0x99000000.toInt())
        }
        texts.addView(ui.text(place.name, 16f, Color.WHITE, bold = true))
        if (photo.caption.isNotEmpty()) texts.addView(ui.text(photo.caption, 14f, Color.WHITE), ui.lp(top = 2))
        texts.addView(ui.text(photo.credit, 11.5f, 0xCCFFFFFF.toInt()), ui.lp(top = 4))
        box.addView(texts, FrameLayout.LayoutParams(ui.match, ui.wrap, Gravity.BOTTOM))
        box.setOnClickListener { dialog.dismiss() }
        dialog.setContentView(box)
        dialog.show()
    }
}
