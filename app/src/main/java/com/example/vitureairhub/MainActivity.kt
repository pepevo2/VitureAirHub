package com.example.vitureairhub

import android.app.ActivityOptions
import android.app.Presentation
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var displayManager: DisplayManager
    private lateinit var sensorManager: SensorManager
    private var rotationSensor: Sensor? = null

    private var glassesPresentation: GlassesHubPresentation? = null
    private var vitureDisplayId: Int = Display.INVALID_DISPLAY

    private val rotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)
    private var baselineYaw = 0f
    private var baselinePitch = 0f
    private var currentYaw = 0f
    private var currentPitch = 0f
    private var isCalibrated = false

    private val sensitivityX = 2.4f
    private val sensitivityY = 3.0f

    private var cursorNormX = 0.5f
    private var cursorNormY = 0.5f

    private lateinit var statusLabel: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)

        val phoneBg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#080B14"), Color.parseColor("#0D1326"))
        )

        val phoneLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = phoneBg
            setPadding(56, 56, 56, 56)
        }

        val title = TextView(this).apply {
            text = "VITURE Air Hub"
            setTextColor(Color.WHITE)
            textSize = 26f
            gravity = Gravity.CENTER
            paint.isFakeBoldText = true
        }

        statusLabel = TextView(this).apply {
            text = "Apunta con tu Fold7 para mover el láser.\nToca la pantalla en cualquier parte para abrir."
            setTextColor(Color.parseColor("#9BA6C4"))
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 64)
        }

        val recenterBtn = Button(this).apply {
            text = "RECENTRAR LÁSER"
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(64, 36, 64, 36)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1D4ED8"))
                cornerRadius = 50f
                setStroke(2, Color.parseColor("#60A5FA"))
            }
            setOnClickListener { recenterPointer() }
        }

        phoneLayout.addView(title)
        phoneLayout.addView(statusLabel)
        phoneLayout.addView(recenterBtn)

        phoneLayout.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                val clicked = glassesPresentation?.triggerClick(cursorNormX, cursorNormY) ?: false
                if (!clicked) {
                    statusLabel.text = "Apunta sobre una tarjeta e intenta de nuevo"
                }
                true
            } else {
                true
            }
        }

        setContentView(phoneLayout)
        setupDisplayListener()
        checkForGlassesDisplay()
    }

    private fun setupDisplayListener() {
        displayManager.registerDisplayListener(object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = checkForGlassesDisplay()
            override fun onDisplayRemoved(displayId: Int) {
                if (displayId == vitureDisplayId) {
                    glassesPresentation?.dismiss()
                    glassesPresentation = null
                    vitureDisplayId = Display.INVALID_DISPLAY
                    statusLabel.text = "Lentes desconectados"
                }
            }
            override fun onDisplayChanged(displayId: Int) {}
        }, null)
    }

    private fun checkForGlassesDisplay() {
        val displays = displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
        val externalDisplay = displays.firstOrNull()

        if (externalDisplay != null && glassesPresentation == null) {
            vitureDisplayId = externalDisplay.displayId
            glassesPresentation = GlassesHubPresentation(this, externalDisplay) { label, packageName ->
                statusLabel.text = "Abriendo $label..."
                launchAppOnGlasses(packageName)
            }.also { it.show() }
            statusLabel.text = "Lentes conectados ✓\nApunta con tu Fold7 y toca para abrir."
        }
    }

    private fun recenterPointer() {
        baselineYaw = currentYaw
        baselinePitch = currentPitch
        isCalibrated = true
        Toast.makeText(this, "Láser centrado", Toast.LENGTH_SHORT).show()
    }

    private fun launchAppOnGlasses(packageName: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent == null) {
            Toast.makeText(this, "No instalada: $packageName", Toast.LENGTH_SHORT).show()
            statusLabel.text = "No se encontró la app instalada ($packageName)"
            return
        }

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        try {
            if (vitureDisplayId != Display.INVALID_DISPLAY) {
                val options = ActivityOptions.makeBasic()
                    .setLaunchDisplayId(vitureDisplayId)
                    .toBundle()
                startActivity(launchIntent, options)
            } else {
                startActivity(launchIntent)
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Abriendo en pantalla principal...", Toast.LENGTH_SHORT).show()
            startActivity(launchIntent)
        }
    }

    override fun onResume() {
        super.onResume()
        rotationSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_GAME_ROTATION_VECTOR) return

        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
        SensorManager.getOrientation(rotationMatrix, orientationAngles)

        currentYaw = orientationAngles[0]
        currentPitch = orientationAngles[1]

        if (!isCalibrated) {
            baselineYaw = currentYaw
            baselinePitch = currentPitch
            isCalibrated = true
        }

        val deltaYaw = normalizeAngle(currentYaw - baselineYaw)
        val deltaPitch = normalizeAngle(currentPitch - baselinePitch)

        // Dirección derecha-izquierda corregida (sin signo negativo)
        cursorNormX = (0.5f + (deltaYaw * sensitivityX)).coerceIn(0f, 1f)
        cursorNormY = (0.5f + (deltaPitch * sensitivityY)).coerceIn(0f, 1f)

        glassesPresentation?.updateCursor(cursorNormX, cursorNormY)
    }

    private fun normalizeAngle(angle: Float): Float {
        var a = angle
        while (a > Math.PI) a -= (2 * Math.PI).toFloat()
        while (a < -Math.PI) a += (2 * Math.PI).toFloat()
        return a
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

class GlassesHubPresentation(
    context: Context,
    display: Display,
    private val onAppSelected: (String, String) -> Unit
) : Presentation(context, display) {

    private lateinit var rootFrame: FrameLayout
    private lateinit var cursorHalo: View
    private lateinit var cursorDot: View

    private data class AppCard(
        val view: LinearLayout,
        val label: String,
        val pkg: String,
        val accentColor: Int,
        val normalBg: GradientDrawable,
        val hoverBg: GradientDrawable
    )

    private val appCards = mutableListOf<AppCard>()
    private var hoveredCard: AppCard? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val spaceBg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.parseColor("#04060D"),
                Color.parseColor("#0B1021"),
                Color.parseColor("#080614")
            )
        )

        rootFrame = FrameLayout(context).apply {
            background = spaceBg
        }

        val contentContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }

        val header = TextView(context).apply {
            text = "SPACE HUB"
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            letterSpacing = 0.25f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 12)
        }

        val subheader = TextView(context).apply {
            text = "Apunta con tu Fold7 y toca para reproducir"
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 64)
        }

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val apps = listOf(
            Triple("Netflix", "com.netflix.mediaclient", "#E50914"),
            Triple("Disney+", "com.disney.disneyplus", "#113CCF"),
            Triple("Apple TV", "com.apple.atve.androidtv.appletv", "#94A3B8"),
            Triple("Chrome", "com.android.chrome", "#34D399")
        )

        apps.forEach { (label, pkg, hexAccent) ->
            val accent = Color.parseColor(hexAccent)
            val normalBg = GradientDrawable().apply {
                setColor(Color.parseColor("#CC141B2D"))
                cornerRadius = 38f
                setStroke(2, Color.parseColor("#33FFFFFF"))
            }
            val hoverBg = GradientDrawable().apply {
                setColor(Color.parseColor("#EE1E293B"))
                cornerRadius = 38f
                setStroke(5, accent)
            }

            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = normalBg
                val lp = LinearLayout.LayoutParams(280, 320).apply {
                    setMargins(28, 28, 28, 28)
                }
                layoutParams = lp
                setPadding(24, 24, 24, 24)
            }

            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(accent)
                }
                layoutParams = LinearLayout.LayoutParams(28, 28).apply {
                    bottomMargin = 28
                }
            }

            val nameView = TextView(context).apply {
                text = label
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                gravity = Gravity.CENTER
                paint.isFakeBoldText = true
            }

            card.addView(dot)
            card.addView(nameView)

            appCards.add(AppCard(card, label, pkg, accent, normalBg, hoverBg))
            row.addView(card)
        }

        contentContainer.addView(header)
        contentContainer.addView(subheader)
        contentContainer.addView(row)

        rootFrame.addView(
            contentContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // Halo del láser (efecto glow circular)
        cursorHalo = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#4438BDF8"))
                setStroke(3, Color.parseColor("#AA38BDF8"))
            }
            elevation = 20f
        }
        rootFrame.addView(cursorHalo, FrameLayout.LayoutParams(56, 56))

        // Núcleo brillante del láser
        cursorDot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
            elevation = 22f
        }
        rootFrame.addView(cursorDot, FrameLayout.LayoutParams(16, 16))

        setContentView(rootFrame)
    }

    fun updateCursor(normX: Float, normY: Float) {
        if (!::rootFrame.isInitialized || rootFrame.width == 0 || rootFrame.height == 0) return
        val px = normX * rootFrame.width
        val py = normY * rootFrame.height

        cursorHalo.x = px - 28f
        cursorHalo.y = py - 28f
        cursorDot.x = px - 8f
        cursorDot.y = py - 8f

        val found = findCardAt(px.roundToInt(), py.roundToInt())
        if (found != hoveredCard) {
            hoveredCard?.let {
                it.view.background = it.normalBg
                it.view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
            }
            hoveredCard = found
            hoveredCard?.let {
                it.view.background = it.hoverBg
                it.view.animate().scaleX(1.08f).scaleY(1.08f).setDuration(120).start()
            }
        }
    }

    private fun findCardAt(tapX: Int, tapY: Int): AppCard? {
        val location = IntArray(2)
        for (card in appCards) {
            card.view.getLocationInWindow(location)
            val left = location[0]
            val top = location[1]
            val right = left + card.view.width
            val bottom = top + card.view.height

            if (tapX in left..right && tapY in top..bottom) {
                return card
            }
        }
        return null
    }

    fun triggerClick(normX: Float, normY: Float): Boolean {
        if (!::rootFrame.isInitialized || rootFrame.width == 0) return false
        val tapX = (normX * rootFrame.width).roundToInt()
        val tapY = (normY * rootFrame.height).roundToInt()

        val card = findCardAt(tapX, tapY)
        if (card != null) {
            onAppSelected(card.label, card.pkg)
            return true
        }
        return false
    }
}
