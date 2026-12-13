package app.viaggi

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * «Torna a casa»: una freccia che punta verso l'alloggio (bussola del telefono + GPS, senza internet), quanto manca
 * a piedi, e l'indirizzo grande da mostrare al tassista.
 */
class HomeActivity : Activity(), SensorEventListener, LocationListener {

    private lateinit var ui: Ui
    private lateinit var arrow: ImageView
    private lateinit var distance: TextView
    private lateinit var detail: TextView
    private var stay: Stay = Stay()
    private var here: Location? = null
    /** Dove guarda il telefono, in gradi da nord (null senza bussola). */
    private var heading: Float? = null
    private var shown = 0f
    private var sensors: SensorManager? = null
    private var locations: LocationManager? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        val store = Store.get(this)
        val trip = store.current()
        stay = trip?.stay ?: Stay()
        val guide = trip?.let { store.guide(it.guideId) }
        val page = ui.page("Torna a casa", stay.name.ifEmpty { "L'alloggio" })
        val body = page.body

        if (!stay.located) {
            val card = ui.card(body)
            card.addView(ui.text("Manca la posizione dell'alloggio: aprila in «Il viaggio» e tocca «Cerca l'indirizzo» o " +
                "«Scegli sulla mappa».", 15f), ui.lp(bottom = 6))
            if (trip != null) card.addView(ui.button("Apri Il viaggio") {
                startActivity(Intent(this, TripActivity::class.java).putExtra(TripActivity.EXTRA_ID, trip.id))
                finish()
            }, ui.lp(top = 6, bottom = 6))
            return
        }

        val compass = ui.card(body)
        compass.gravity = Gravity.CENTER_HORIZONTAL
        arrow = ImageView(this).apply {
            setImageResource(R.drawable.ic_navigation)
            imageTintList = ColorStateList.valueOf(ui.color(R.color.tile_home))
        }
        compass.addView(arrow, LinearLayout.LayoutParams(ui.dp(170), ui.dp(170)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = ui.dp(12)
        })
        distance = ui.text("…", 40f, bold = true).apply { gravity = Gravity.CENTER }
        compass.addView(distance, ui.lp(top = 8))
        detail = ui.text("Cerco la tua posizione: all'aperto ci vuole qualche secondo.", 15f, ui.color(R.color.muted)).apply {
            gravity = Gravity.CENTER
        }
        compass.addView(detail, ui.lp(top = 2, bottom = 12))

        val where = ui.card(body, "Indirizzo")
        where.addView(ui.text(stay.address.ifEmpty { "—" }, 22f, bold = true), ui.lp())
        val buttons = ui.row()
        buttons.addView(ui.chip("Mostra al tassista", ui.color(R.color.on_header), ui.color(R.color.header_end)) {
            taxi(guide?.taxi ?: "")
        })
        buttons.addView(ui.chip("Portami a casa", ui.color(R.color.accent_text), ui.color(R.color.selected)) {
            Navigate.walk(this, stay.lat!!, stay.lon!!, stay.name.ifEmpty { "Casa" })
        }, ui.lp(ui.wrap).apply { leftMargin = ui.dp(8) })
        where.addView(buttons, ui.lp(top = 12, bottom = 8))
        ui.menuRow(where, "Sulla mappa", "Dove sei e dov'è casa", R.drawable.ic_map, divider = true) {
            startActivity(Intent(this, MapActivity::class.java))
        }

        body.addView(ui.text("La freccia usa la bussola del telefono: tienilo in piano, lontano da metalli e magneti. " +
            "Se gira a vuoto, muovi il telefono disegnando un 8 nell'aria.", 12.5f, ui.color(R.color.muted)),
            ui.lp(top = 4).apply { leftMargin = ui.dp(4) })

        sensors = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        locations = getSystemService(Context.LOCATION_SERVICE) as LocationManager
    }

    override fun onResume() {
        super.onResume()
        if (!stay.located) return
        sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
            sensors?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
        startLocation()
    }

    override fun onPause() {
        sensors?.unregisterListener(this)
        runCatching { locations?.removeUpdates(this) }
        super.onPause()
    }

    private fun granted() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (!granted()) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1)
            return
        }
        val manager = locations ?: return
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).forEach { provider ->
            runCatching {
                if (manager.isProviderEnabled(provider)) manager.requestLocationUpdates(provider, 2000L, 2f, this)
            }
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()?.let { last ->
                if (System.currentTimeMillis() - last.time < 10 * 60_000 && (here == null || last.time > here!!.time)) onLocationChanged(last)
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (granted()) startLocation()
        else detail.text = "Senza il permesso della posizione non so dove sei: resta l'indirizzo qui sotto."
    }

    override fun onLocationChanged(location: Location) {
        // un punto più preciso non si sostituisce con uno meno preciso arrivato subito dopo
        val old = here
        if (old != null && location.provider != old.provider && location.accuracy > old.accuracy * 2 &&
            location.time - old.time < 20_000) return
        here = location
        update()
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    override fun onSensorChanged(event: SensorEvent) {
        val matrix = FloatArray(9)
        SensorManager.getRotationMatrixFromVector(matrix, event.values)
        val angles = FloatArray(3)
        SensorManager.getOrientation(matrix, angles)
        var north = Math.toDegrees(angles[0].toDouble()).toFloat()
        // la bussola punta al nord magnetico: a Parigi è quasi uguale, altrove si corregge
        here?.let { north += GeomagneticField(it.latitude.toFloat(), it.longitude.toFloat(), it.altitude.toFloat(), it.time).declination }
        heading = (north + 360) % 360
        update()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun update() {
        val loc = here ?: return
        val meters = Geo.meters(loc.latitude, loc.longitude, stay.lat!!, stay.lon!!)
        val bearing = Geo.bearing(loc.latitude, loc.longitude, stay.lat!!, stay.lon!!).toFloat()
        if (meters < 40) {
            distance.text = "Sei arrivato"
            detail.text = "Casa è qui intorno (la posizione ha un margine di ${loc.accuracy.toInt()} m)."
            arrow.rotation = 0f
            return
        }
        distance.text = Geo.distance(meters)
        val way = "verso ${Geo.compass(bearing.toDouble())}"
        detail.text = if (meters > 30_000) "Sei lontano dalla città: $way" else "${Geo.walk(meters)} · $way"
        val target = bearing - (heading ?: 0f)
        // giro più corto, e un po' smorzato perché la bussola trema
        var delta = ((target - shown) % 360 + 540) % 360 - 180
        if (heading == null) delta = target - shown
        shown += delta * 0.35f
        arrow.rotation = shown
        if (heading == null) detail.text = detail.text.toString() + "\n(senza bussola: la freccia segna il nord in alto)"
    }

    /** L'indirizzo a tutto schermo, con la frase per il tassista nella lingua del posto. */
    private fun taxi(phrase: String) {
        val box = ui.column().apply { setPadding(ui.dp(24), ui.dp(24), ui.dp(24), ui.dp(8)) }
        if (phrase.isNotEmpty()) box.addView(ui.text(phrase, 22f), ui.lp(bottom = 18))
        box.addView(ui.text(stay.address, 34f, bold = true), ui.lp())
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_NoActionBar_Fullscreen)
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton("Chiudi", null)
            .show()
    }
}
