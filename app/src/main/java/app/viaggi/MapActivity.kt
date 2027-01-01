package app.viaggi

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.RectF
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import java.time.LocalDate
import java.util.UUID

/**
 * La mappa senza rete (il file .pmtiles della guida, disegnato da MapLibre): i luoghi a pallini colorati per
 * categoria, i posti per la colazione con la tazzina e quelli per pranzo e cena con le posate, la casa, la propria
 * posizione. «Colazione» e «Pranzo e cena» lasciano solo quelli, con la spesa e i minuti a piedi da casa. Tocco su un luogo: la sua scheda in basso; tocco lungo: aggiungi un luogo.
 * Con [EXTRA_PICK] serve a scegliere un punto (la posizione dell'alloggio).
 */
class MapActivity : Activity() {

    companion object {
        const val EXTRA_PLACE = "luogo"
        const val EXTRA_PICK = "scegli"
        const val EXTRA_GUIDE = "guida"
        const val EXTRA_LAT = "lat"
        const val EXTRA_LON = "lon"
        private const val REQUEST_LOCATION = 3

        fun showPlace(activity: Activity, id: String) {
            activity.startActivity(Intent(activity, MapActivity::class.java).putExtra(EXTRA_PLACE, id))
        }
    }

    private lateinit var ui: Ui
    private lateinit var store: Store
    private var trip: Trip? = null
    private var guide: Guide? = null
    private var mapView: MapView? = null
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private var pick = false
    private lateinit var sheet: LinearLayout
    private lateinit var root: FrameLayout
    /** Sulla mappa solo i posti per questo pasto (null: tutti i luoghi). */
    private var meal: Meal? = null
    private val mealChips = HashMap<Meal, TextView>()
    private var mealRow: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        store = Store.get(this)
        pick = intent.getBooleanExtra(EXTRA_PICK, false)
        trip = store.current()
        val guideId = intent.getStringExtra(EXTRA_GUIDE) ?: trip?.guideId ?: ""
        guide = store.guide(guideId)
        ui.edgeToEdge()

        root = FrameLayout(this).apply { setBackgroundColor(ui.color(R.color.bg)) }
        setContentView(root)

        val file = store.mapFile(guideId)
        val styleJson = runCatching { assets.open("mappa/stile.json").bufferedReader().use { it.readText() } }.getOrNull()
        if (guide == null || !store.hasMap(guideId) || styleJson == null) {
            missing(guideId, styleJson == null)
            return
        }

        MapLibre.getInstance(this)
        val view = MapView(this)
        mapView = view
        view.onCreate(savedInstanceState)
        root.addView(view, FrameLayout.LayoutParams(ui.match, ui.match))
        overlay()

        view.getMapAsync { m ->
            map = m
            val g = guide!!
            if (g.bbox.size == 4) {
                // non si va fuori dalla mappa scaricata (sarebbe tutto grigio)
                m.setLatLngBoundsForCameraTarget(LatLngBounds.from(g.bbox[3], g.bbox[2], g.bbox[1], g.bbox[0]))
            }
            m.setMinZoomPreference(9.0)
            m.setMaxZoomPreference(19.0)
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            m.uiSettings.isCompassEnabled = false
            m.cameraPosition = start(g)
            val json = styleJson.replace("pmtiles://__MAPPA__", "pmtiles://file://" + file.absolutePath)
            m.setStyle(Style.Builder().fromJson(json)) { s ->
                style = s
                if (!pick) {
                    addLayers(s)
                    m.addOnMapClickListener { point -> tapped(point) }
                    m.addOnMapLongClickListener { point -> longPressed(point) }
                    intent.getStringExtra(EXTRA_PLACE)?.let { id -> trip?.let { t -> store.place(t, id) }?.let { select(it) } }
                }
                enableLocation()
            }
        }
    }

    /** Dove si apre la mappa: il luogo chiesto, il punto da scegliere, la casa o il centro della città. */
    private fun start(g: Guide): CameraPosition {
        val place = intent.getStringExtra(EXTRA_PLACE)?.let { id -> trip?.let { store.place(it, id) } }
        val lat = intent.getDoubleExtra(EXTRA_LAT, Double.NaN)
        val lon = intent.getDoubleExtra(EXTRA_LON, Double.NaN)
        val stay = trip?.stay?.takeIf { it.located && trip?.guideId == g.id }
        val (target, zoom) = when {
            place != null -> LatLng(place.lat, place.lon) to 16.0
            !lat.isNaN() && !lon.isNaN() -> LatLng(lat, lon) to 17.0
            pick -> LatLng(g.lat, g.lon) to g.zoom
            stay != null -> LatLng(stay.lat!!, stay.lon!!) to 14.5
            else -> LatLng(g.lat, g.lon) to g.zoom
        }
        return CameraPosition.Builder().target(target).zoom(zoom).build()
    }

    /** Senza mappa: cosa manca e il pulsante per scaricarla. */
    private fun missing(guideId: String, noStyle: Boolean) {
        val page = ui.page("Mappa", guide?.name ?: "")
        val card = ui.card(page.body)
        when {
            noStyle -> card.addView(ui.text("Lo stile della mappa manca da questa versione dell'app: aggiornala.", 15f), ui.lp(bottom = 8))
            guideId.isEmpty() -> card.addView(ui.text("Prima crea un viaggio e scegli la città.", 15f), ui.lp(bottom = 8))
            else -> {
                card.addView(ui.text("La mappa non è ancora sul telefono. Scaricala adesso, meglio col Wi-Fi: poi " +
                    "funziona anche senza internet.", 15f), ui.lp())
                card.addView(ui.button("Scarica la mappa") {
                    Downloads.start(this, guideId, guide?.name ?: guideId, withMap = true) { ok -> if (ok) recreate() }
                }, ui.lp(top = 12, bottom = 6))
            }
        }
    }

    // ---- i comandi sopra la mappa

    private fun overlay() {
        val top = ui.row()
        top.addView(ui.iconButton(R.drawable.ic_back, ui.color(R.color.ink), ui.color(R.color.card), 44) { finish() }.apply {
            elevation = ui.dpf(3f)
        })
        val title = ui.text(if (pick) "Tocca e trascina: il punto è al centro" else (guide?.name ?: "Mappa"), 15f, bold = true).apply {
            background = ui.rounded(ui.color(R.color.card), 22)
            setPadding(ui.dp(16), ui.dp(11), ui.dp(16), ui.dp(11))
            elevation = ui.dpf(3f)
        }
        top.addView(title, LinearLayout.LayoutParams(ui.wrap, ui.wrap).apply { leftMargin = ui.dp(10) })
        root.addView(top, FrameLayout.LayoutParams(ui.match, ui.wrap, Gravity.TOP))

        val meals = if (pick) emptyList() else trip?.let { t -> store.places(t).mapNotNull { it.meal }.distinct().sorted() } ?: emptyList()
        if (meals.isNotEmpty()) {
            val row = ui.row().apply {
                clipChildren = false
                clipToPadding = false
            }
            meals.forEachIndexed { i, m ->
                val chip = ui.chip("", 0, 0) { showMeal(if (meal == m) null else m) }.apply {
                    textSize = 14f
                    setPadding(ui.dp(14), ui.dp(9), ui.dp(14), ui.dp(9))
                    elevation = ui.dpf(3f)
                }
                mealChips[m] = chip
                row.addView(chip, LinearLayout.LayoutParams(ui.wrap, ui.wrap).apply { if (i > 0) leftMargin = ui.dp(8) })
            }
            mealRow = row
            paintChips()
            root.addView(row, FrameLayout.LayoutParams(ui.wrap, ui.wrap, Gravity.TOP or Gravity.START))
        }

        val side = ui.column()
        val me = ui.iconButton(R.drawable.ic_my_location, ui.color(R.color.header_end), ui.color(R.color.card), 48) { goToMe() }
        me.elevation = ui.dpf(3f)
        side.addView(me)
        if (!pick && trip?.stay?.located == true) {
            val home = ui.iconButton(R.drawable.ic_home, ui.color(R.color.tile_home), ui.color(R.color.card), 48) { goHome() }
            home.elevation = ui.dpf(3f)
            side.addView(home, LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)).apply { topMargin = ui.dp(12) })
        }
        root.addView(side, FrameLayout.LayoutParams(ui.wrap, ui.wrap, Gravity.END or Gravity.BOTTOM))

        sheet = ui.column().apply {
            background = ui.rounded(ui.color(R.color.card), 20)
            setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
            elevation = ui.dpf(6f)
            visibility = View.GONE
        }
        root.addView(sheet, FrameLayout.LayoutParams(ui.match, ui.wrap, Gravity.BOTTOM))

        if (pick) {
            // il segnaposto al centro: la punta è il punto scelto
            val pin = ImageView(this).apply {
                setImageResource(R.drawable.ic_place)
                imageTintList = android.content.res.ColorStateList.valueOf(ui.color(R.color.tile_home))
            }
            root.addView(pin, FrameLayout.LayoutParams(ui.dp(44), ui.dp(44), Gravity.CENTER).apply { bottomMargin = ui.dp(40) })
            sheet.visibility = View.VISIBLE
            sheet.addView(ui.text("Sposta la mappa finché la punta è sull'alloggio.", 14f, ui.color(R.color.muted)), ui.lp())
            sheet.addView(ui.button("Usa questo punto") {
                val target = map?.cameraPosition?.target ?: return@button
                setResult(RESULT_OK, Intent().putExtra(EXTRA_LAT, target.latitude).putExtra(EXTRA_LON, target.longitude))
                finish()
            }, ui.lp(top = 10))
        }

        root.setOnApplyWindowInsetsListener { _, insets ->
            val (statusBar, navBar) = ui.bars(insets)
            top.setPadding(ui.dp(12), statusBar + ui.dp(10), ui.dp(12), 0)
            (mealRow?.layoutParams as? FrameLayout.LayoutParams)?.apply {
                leftMargin = ui.dp(12)
                topMargin = statusBar + ui.dp(64)
            }
            (side.layoutParams as FrameLayout.LayoutParams).apply {
                rightMargin = ui.dp(14)
                bottomMargin = navBar + ui.dp(if (sheet.visibility == View.VISIBLE) 190 else 28)
            }
            (sheet.layoutParams as FrameLayout.LayoutParams).apply {
                leftMargin = ui.dp(10)
                rightMargin = ui.dp(10)
                bottomMargin = navBar + ui.dp(10)
            }
            side.requestLayout()
            insets
        }
        root.requestApplyInsets()
    }

    // ---- i luoghi sulla mappa

    private fun features(): FeatureCollection {
        val t = trip ?: return FeatureCollection.fromFeatures(emptyList())
        val list = store.places(t).filter { meal == null || it.meal == meal }.map { p ->
            Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply {
                addStringProperty("id", p.id)
                addStringProperty("nome", p.name)
                addStringProperty("pasto", p.meal?.id ?: "")
                addStringProperty("etichetta", listOf(p.name, listOf(p.budget, walkFromHome(p)).filter { it.isNotEmpty() }
                    .joinToString(" · ")).filter { it.isNotEmpty() }.joinToString("\n"))
                addStringProperty("colore", String.format("#%06X", Categories.of(p).color and 0xFFFFFF))
                addNumberProperty("stelle", t.starsOf(p.id))
                addStringProperty("stelle_icona", "stelle-${t.starsOf(p.id)}")
                addNumberProperty("visto", if (p.id in t.visited) 1 else 0)
            }
        }
        return FeatureCollection.fromFeatures(list)
    }

    /** «4 min»: a piedi dall'alloggio (vuoto se non si sa dov'è, o se è lontano). */
    private fun walkFromHome(p: Place): String {
        val stay = trip?.stay?.takeIf { it.located } ?: return ""
        val minutes = Geo.walkMinutes(Geo.meters(stay.lat!!, stay.lon!!, p.lat, p.lon))
        return if (minutes < 60) "$minutes min" else ""
    }

    private fun addLayers(s: Style) {
        val food = Expression.neq(Expression.get("pasto"), Expression.literal(""))
        val notFood = Expression.eq(Expression.get("pasto"), Expression.literal(""))
        s.addSource(GeoJsonSource("luoghi", features()))
        val stars = Expression.get("stelle")
        s.addLayer(CircleLayer("luoghi", "luoghi").withProperties(
            PropertyFactory.circleColor(Expression.toColor(Expression.get("colore"))),
            PropertyFactory.circleRadius(Expression.interpolate(Expression.linear(), Expression.zoom(),
                Expression.stop(11, Expression.literal(4f)),
                Expression.stop(16, Expression.literal(9f)))),
            PropertyFactory.circleStrokeColor("#FFFFFF"),
            PropertyFactory.circleStrokeWidth(2f),
            // i luoghi già visti più chiari
            PropertyFactory.circleOpacity(Expression.switchCase(
                Expression.eq(Expression.get("visto"), Expression.literal(1)), Expression.literal(0.45f), Expression.literal(1f))),
        ).withFilter(notFood))
        s.addLayer(SymbolLayer("luoghi-nomi", "luoghi").withProperties(
            PropertyFactory.textField(Expression.get("nome")),
            PropertyFactory.textFont(arrayOf("Noto-Medium")),
            PropertyFactory.textSize(12.5f),
            PropertyFactory.textColor(Expression.toColor(Expression.get("colore"))),
            PropertyFactory.textHaloColor("#FFFFFF"),
            PropertyFactory.textHaloWidth(1.8f),
            PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
            PropertyFactory.textOffset(arrayOf(0f, 0.9f)),
            PropertyFactory.textMaxWidth(9f),
            PropertyFactory.symbolSortKey(Expression.product(stars, Expression.literal(-1))),
        ).withFilter(notFood).apply { minZoom = 13.5f })

        // dove mangiare: la tazzina o le posate, grandi, col nome, quanto si spende e i minuti da casa
        Meal.entries.forEach { s.addImage("pasto-${it.id}", ui.marker(it.icon, Categories.of(it.id).color, 38)) }
        s.addLayer(SymbolLayer("pasti", "luoghi").withProperties(
            PropertyFactory.iconImage(Expression.concat(Expression.literal("pasto-"), Expression.get("pasto"))),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
            PropertyFactory.iconSize(Expression.interpolate(Expression.linear(), Expression.zoom(),
                Expression.stop(11, Expression.literal(0.5f)),
                Expression.stop(14, Expression.literal(1f)))),
            PropertyFactory.iconOpacity(Expression.switchCase(
                Expression.eq(Expression.get("visto"), Expression.literal(1)), Expression.literal(0.55f), Expression.literal(1f))),
        ).withFilter(food))
        s.addLayer(SymbolLayer("pasti-nomi", "luoghi").withProperties(
            PropertyFactory.textField(Expression.get("etichetta")),
            PropertyFactory.textFont(arrayOf("Noto-Medium")),
            PropertyFactory.textSize(13f),
            PropertyFactory.textColor(Expression.toColor(Expression.get("colore"))),
            PropertyFactory.textHaloColor("#FFFFFF"),
            PropertyFactory.textHaloWidth(2f),
            PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
            PropertyFactory.textOffset(arrayOf(0f, 1.5f)),
            PropertyFactory.textMaxWidth(10f),
        ).withFilter(food).apply { minZoom = 13f })

        // le stelle: una targhetta con 1, 2 o 3 stelle d'oro sopra il pallino, sempre visibile
        (1..3).forEach { s.addImage("stelle-$it", starBadge(it)) }
        // sopra la tazzina e le posate, che sono più grandi, la targhetta sta più in alto
        listOf(Triple("luoghi-stelle", notFood, -7f), Triple("pasti-stelle", food, -19f)).forEach { (id, which, up) ->
            s.addLayer(SymbolLayer(id, "luoghi").withProperties(
                PropertyFactory.iconImage(Expression.get("stelle_icona")),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                PropertyFactory.iconOffset(arrayOf(0f, up)),
                PropertyFactory.symbolSortKey(Expression.product(stars, Expression.literal(-1))),
                PropertyFactory.iconOpacity(Expression.switchCase(
                    Expression.eq(Expression.get("visto"), Expression.literal(1)), Expression.literal(0.55f), Expression.literal(1f))),
            ).withFilter(Expression.all(which, Expression.gt(stars, Expression.literal(0)))))
        }

        val stay = trip?.stay
        if (stay != null && stay.located) {
            s.addImage("casa", ui.marker(R.drawable.ic_home, ui.color(R.color.tile_home)))
            s.addSource(GeoJsonSource("casa", Feature.fromGeometry(Point.fromLngLat(stay.lon!!, stay.lat!!))))
            s.addLayer(SymbolLayer("casa", "casa").withProperties(
                PropertyFactory.iconImage("casa"),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ))
        }
    }

    /** Una targhetta bianca con [n] stelle d'oro disegnate (non col font della mappa, che la stella non ce l'ha). */
    private fun starBadge(n: Int): android.graphics.Bitmap {
        val star = ui.dpf(13f)
        val gap = ui.dpf(1.5f)
        val pad = ui.dpf(5f)
        val shadow = ui.dpf(2f)
        val w = (pad * 2 + n * star + (n - 1) * gap + shadow * 2).toInt()
        val h = (pad * 2 + star + shadow * 2).toInt()
        val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.color = 0xFFFFFFFF.toInt()
        paint.setShadowLayer(shadow, 0f, shadow / 3, 0x55000000)
        canvas.drawRoundRect(RectF(shadow, shadow, w - shadow, h - shadow), (h - shadow * 2) / 2, (h - shadow * 2) / 2, paint)
        paint.clearShadowLayer()
        for (i in 0 until n) {
            val cx = shadow + pad + i * (star + gap) + star / 2
            val cy = shadow + pad + star / 2 + star * 0.04f
            val path = android.graphics.Path()
            for (p in 0 until 10) {
                val r = if (p % 2 == 0) star / 2 else star / 2 * 0.45f
                val a = Math.toRadians(-90.0 + p * 36.0)
                val x = cx + (r * Math.cos(a)).toFloat()
                val y = cy + (r * Math.sin(a)).toFloat()
                if (p == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            paint.style = android.graphics.Paint.Style.FILL
            paint.color = 0xFFF5B83D.toInt()
            canvas.drawPath(path, paint)
            paint.style = android.graphics.Paint.Style.STROKE
            paint.strokeWidth = ui.dpf(1f)
            paint.strokeJoin = android.graphics.Paint.Join.ROUND
            paint.color = 0xFFB07A10.toInt()
            canvas.drawPath(path, paint)
        }
        return bitmap
    }

    // ---- colazione, pranzo e cena

    private fun paintChips() {
        mealChips.forEach { (m, chip) ->
            val on = m == meal
            val category = Categories.of(m.id)
            chip.text = "${m.emoji} ${category.label}" + if (on) "  ✕" else ""
            chip.setTextColor(if (on) 0xFFFFFFFF.toInt() else ui.color(R.color.ink))
            chip.background = ui.rounded(if (on) category.color else ui.color(R.color.card), 20)
        }
    }

    /** Solo i posti per un pasto (e la casa), con le schedine da scorrere in basso; null: di nuovo tutti i luoghi. */
    private fun showMeal(only: Meal?) {
        val m = map ?: return
        if (style == null) return
        meal = only
        paintChips()
        refresh()
        hideSheet()
        if (only == null) return
        val t = trip ?: return
        val stay = t.stay
        val all = store.places(t).filter { it.meal == only }.map { LatLng(it.lat, it.lon) }
        // quelli lontani da casa restano sulla mappa, ma fuori dall'inquadratura: altrimenti è tutto troppo piccolo
        val near = if (stay.located) all.filter { Geo.meters(stay.lat!!, stay.lon!!, it.latitude, it.longitude) < 1500 } else all
        val points = (if (near.size >= 2) near else all).toMutableList()
        // la casa nell'inquadratura solo se è da quelle parti
        if (stay.located && points.any { Geo.meters(stay.lat!!, stay.lon!!, it.latitude, it.longitude) < 2500 }) {
            points += LatLng(stay.lat!!, stay.lon!!)
        }
        if (points.size < 2) {
            points.firstOrNull()?.let { m.animateCamera(CameraUpdateFactory.newLatLngZoom(it, 16.0), 600) }
            return
        }
        val bounds = LatLngBounds.Builder().includes(points).build()
        m.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, ui.dp(48), ui.dp(140), ui.dp(48), ui.dp(210)), 600)
    }

    /** Le schedine dei posti per [only], dai più vicini a casa (o al centro): un tocco apre il posto. */
    private fun mealCards(only: Meal) {
        val t = trip ?: return
        val g = guide ?: return
        val stay = t.stay.takeIf { it.located }
        val lat = stay?.lat ?: g.lat
        val lon = stay?.lon ?: g.lon
        val today = LocalDate.now()
        sheet.removeAllViews()
        sheet.addView(ui.text(if (stay != null) "Dal più vicino a casa" else "Dal più vicino al centro", 15f, bold = true), ui.lp())
        sheet.addView(ui.text(only.legend, 12.5f, ui.color(R.color.muted)), ui.lp(top = 1, bottom = 10))
        val row = ui.row().apply { gravity = Gravity.TOP }
        store.places(t).filter { it.meal == only }.sortedBy { Geo.meters(lat, lon, it.lat, it.lon) }.forEachIndexed { i, p ->
            val card = ui.column().apply {
                setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
                ui.touchable(this, 14, ui.color(R.color.selected))
                setOnClickListener { select(p) }
            }
            card.addView(ui.text(p.name, 14.5f, bold = true).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, ui.lp())
            card.addView(ui.text(listOf(p.budget, walkFromHome(p)).filter { it.isNotEmpty() }.joinToString(" · "), 13.5f,
                ui.color(R.color.accent_text), bold = true), ui.lp(top = 2))
            val closed = if (p.closedOn(today)) "oggi chiuso" else Dates.closedDuring(p, t.days)
            card.addView(ui.text(closed.ifEmpty { p.zone }, 12.5f, ui.color(if (closed.isEmpty()) R.color.muted else R.color.warn)).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, ui.lp(top = 2))
            row.addView(card, LinearLayout.LayoutParams(ui.dp(164), ui.wrap).apply { if (i > 0) leftMargin = ui.dp(8) })
        }
        sheet.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }, ui.lp())
        showSheet()
    }

    private fun refresh() {
        trip = trip?.let { store.trip(it.id) }
        (style?.getSource("luoghi") as? GeoJsonSource)?.setGeoJson(features())
    }

    private fun tapped(point: LatLng): Boolean {
        val m = map ?: return false
        val p = m.projection.toScreenLocation(point)
        val r = ui.dpf(14f)
        val box = RectF(p.x - r, p.y - r, p.x + r, p.y + r)
        if (m.queryRenderedFeatures(box, "casa").isNotEmpty()) {
            showHome()
            return true
        }
        val id = m.queryRenderedFeatures(box, "pasti", "pasti-stelle", "luoghi-stelle", "luoghi",
            "pasti-nomi", "luoghi-nomi").firstOrNull()?.getStringProperty("id")
        val place = id?.let { i -> trip?.let { store.place(it, i) } }
        if (place == null) {
            hideSheet()
            return false
        }
        select(place)
        return true
    }

    private fun select(place: Place) {
        val t = trip ?: return
        sheet.removeAllViews()
        val head = ui.row()
        head.addView(ui.dot(Categories.of(place).color, 12), LinearLayout.LayoutParams(ui.dp(12), ui.dp(12)).apply {
            rightMargin = ui.dp(10)
        })
        head.addView(ui.text(place.name, 17f, bold = true), LinearLayout.LayoutParams(0, ui.wrap, 1f))
        head.addView(ui.iconButton(R.drawable.ic_close, ui.color(R.color.muted), null, 32) { hideSheet() })
        sheet.addView(head, ui.lp())
        val today = LocalDate.now()
        val muted = ui.color(R.color.muted)
        val ink = ui.color(R.color.ink)
        val warn = ui.color(R.color.warn)
        val lines = listOfNotNull(
            listOf(Categories.of(place).one, place.zone).filter { it.isNotEmpty() }.joinToString(" · ") to muted,
            place.warning.takeIf { it.isNotEmpty() }?.let { it to warn },
            place.hours.takeIf { it.isNotEmpty() }?.let { "Orari: $it" to ink },
            if (place.closedOn(today) && !place.shut) "Oggi è chiuso" to warn else null,
            Dates.closedDuring(place, t.days).takeIf { it.isNotEmpty() }?.let { it.replaceFirstChar { c -> c.uppercase() } to warn },
            place.price.takeIf { it.isNotEmpty() }?.let { "Prezzo: $it" to ink },
            place.metro.takeIf { it.isNotEmpty() }?.let { "Metro: $it" to ink },
        )
        lines.forEachIndexed { i, (line, color) ->
            sheet.addView(ui.text(line, 14f, color).apply {
                maxLines = 3
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, ui.lp(top = if (i == 0) 2 else 4))
        }
        val actions = ui.row()
        actions.addView(ui.chip("Scheda", ui.color(R.color.on_header), ui.color(R.color.header_end)) {
            PlaceActivity.open(this, place.id)
        })
        actions.addView(ui.chip("Portami lì", ui.color(R.color.accent_text), ui.color(R.color.selected)) {
            Navigate.walk(this, place.lat, place.lon, place.name)
        }, ui.lp(ui.wrap).apply { leftMargin = ui.dp(8) })
        sheet.addView(actions, ui.lp(top = 12))
        showSheet()
        map?.animateCamera(CameraUpdateFactory.newLatLng(LatLng(place.lat, place.lon)), 400)
    }

    private fun showHome() {
        val stay = trip?.stay ?: return
        sheet.removeAllViews()
        val head = ui.row()
        head.addView(ui.text(stay.name.ifEmpty { "Casa" }, 17f, bold = true), LinearLayout.LayoutParams(0, ui.wrap, 1f))
        head.addView(ui.iconButton(R.drawable.ic_close, ui.color(R.color.muted), null, 32) { hideSheet() })
        sheet.addView(head, ui.lp())
        if (stay.address.isNotEmpty()) sheet.addView(ui.text(stay.address, 14f, ui.color(R.color.muted)), ui.lp(top = 2))
        sheet.addView(ui.chip("Torna a casa", ui.color(R.color.on_header), ui.color(R.color.header_end)) {
            startActivity(Intent(this, HomeActivity::class.java))
        }, LinearLayout.LayoutParams(ui.wrap, ui.wrap).apply { topMargin = ui.dp(12) })
        showSheet()
    }

    private fun showSheet() {
        sheet.visibility = View.VISIBLE
        root.requestApplyInsets()
    }

    private fun hideSheet() {
        if (pick) return
        meal?.let {
            mealCards(it)
            return
        }
        sheet.visibility = View.GONE
        root.requestApplyInsets()
    }

    private fun longPressed(point: LatLng): Boolean {
        val t = trip ?: return false
        val box = ui.column().apply { setPadding(ui.dp(20), ui.dp(4), ui.dp(20), 0) }
        val name = EditText(this).apply {
            hint = "Es. Ristorante trovato per caso"
            isSingleLine = true
        }
        box.addView(name, ui.lp())
        val note = EditText(this).apply { hint = "Nota (facoltativa)" }
        box.addView(note, ui.lp())
        AlertDialog.Builder(this)
            .setTitle("Aggiungi un luogo qui")
            .setView(box)
            .setPositiveButton("Aggiungi") { _, _ ->
                val label = name.text.toString().trim().ifEmpty { "Luogo segnato" }
                val place = Place(id = "mio-" + UUID.randomUUID().toString().take(8), name = label, category = "mio",
                    lat = point.latitude, lon = point.longitude, description = note.text.toString().trim(), mine = true)
                store.save(t.copy(custom = t.custom + place))
                refresh()
                Toast.makeText(this, "Aggiunto: passa agli altri col QR del viaggio.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Annulla", null)
            .show()
        return true
    }

    // ---- la propria posizione

    private fun hasLocation() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun enableLocation() {
        val m = map ?: return
        val s = style ?: return
        if (!hasLocation()) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                REQUEST_LOCATION)
            return
        }
        runCatching {
            val component = m.locationComponent
            if (!component.isLocationComponentActivated) {
                component.activateLocationComponent(LocationComponentActivationOptions.builder(this, s)
                    .useDefaultLocationEngine(true).build())
            }
            component.isLocationComponentEnabled = true
            component.cameraMode = CameraMode.NONE
            component.renderMode = RenderMode.COMPASS
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_LOCATION && hasLocation()) enableLocation()
    }

    @SuppressLint("MissingPermission")
    private fun goToMe() {
        if (!hasLocation()) {
            enableLocation()
            return
        }
        val location = runCatching { map?.locationComponent?.lastKnownLocation }.getOrNull()
        if (location == null) {
            Toast.makeText(this, "Sto cercando la tua posizione: all'aperto ci vuole qualche secondo.", Toast.LENGTH_SHORT).show()
            return
        }
        val g = guide
        if (g != null && g.bbox.size == 4 && (location.longitude !in g.bbox[0]..g.bbox[2] || location.latitude !in g.bbox[1]..g.bbox[3])) {
            Toast.makeText(this, "Sei fuori dalla mappa di ${g.name}.", Toast.LENGTH_SHORT).show()
            return
        }
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(location.latitude, location.longitude), 16.0), 600)
    }

    private fun goHome() {
        val stay = trip?.stay ?: return
        if (!stay.located) return
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(stay.lat!!, stay.lon!!), 16.0), 600)
    }

    // ---- la vita della mappa

    override fun onStart() {
        super.onStart()
        mapView?.onStart()
    }

    override fun onResume() {
        super.onResume()
        mapView?.onResume()
        if (style != null && !pick) refresh()
    }

    override fun onPause() {
        mapView?.onPause()
        super.onPause()
    }

    override fun onStop() {
        mapView?.onStop()
        super.onStop()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapView?.onLowMemory()
    }

    override fun onDestroy() {
        mapView?.onDestroy()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView?.onSaveInstanceState(outState)
    }
}

/** Aprire la navigazione a piedi in un'altra app (Google Maps, Organic Maps…), se c'è. */
object Navigate {
    fun walk(activity: Activity, lat: Double, lon: Double, label: String) {
        val google = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("google.navigation:q=$lat,$lon&mode=w"))
        val geo = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:$lat,$lon?q=$lat,$lon(" + android.net.Uri.encode(label) + ")"))
        val ok = runCatching { activity.startActivity(google) }.isSuccess || runCatching { activity.startActivity(geo) }.isSuccess
        if (!ok) Toast.makeText(activity, "Non c'è un'app di navigazione: usa la mappa di Viaggi.", Toast.LENGTH_LONG).show()
    }
}
