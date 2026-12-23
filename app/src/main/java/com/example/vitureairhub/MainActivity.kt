package com.example.vitureairhub

import android.app.ActivityOptions
import android.app.Presentation
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Bundle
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

    private val sensitivityX = 2.6f
    private val sensitivityY = 3.2f

    private var cursorNormX = 0.5f
    private var cursorNormY = 0.5f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)

        val phoneLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0D0D12"))
            setPadding(48, 48, 48, 48)
        }

        val statusText = TextView(this).apply {
            text = "VITURE Air Hub\n\nTap anywhere to CLICK\nPoint your Fold7 to move the cursor"
            setTextColor(Color.parseColor("#B0B0C0"))
            textSize = 18f
            gravity = Gravity.CENTER
        }

        val recenterBtn = Button(this).apply {
            text = "RECENTER POINTER"
            setPadding(48, 32, 48, 32)
            setOnClickListener { recenterPointer() }
        }

        phoneLayout.addView(statusText)
        phoneLayout.addView(View(this).apply { minimumHeight = 80 })
        phoneLayout.addView(recenterBtn)

        phoneLayout.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                glassesPresentation?.triggerClick(cursorNormX, cursorNormY)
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
            glassesPresentation = GlassesHubPresentation(this, externalDisplay) { packageName ->
                launchAppOnGlasses(packageName)
            }.also { it.show() }
        }
    }

    private fun recenterPointer() {
        baselineYaw = currentYaw
        baselinePitch = currentPitch
        isCalibrated = true
        Toast.makeText(this, "Pointer centered", Toast.LENGTH_SHORT).show()
    }

    private fun launchAppOnGlasses(packageName: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent == null) {
            Toast.makeText(this, "App not installed: $packageName", Toast.LENGTH_SHORT).show()
            return
        }

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)

        if (vitureDisplayId != Display.INVALID_DISPLAY) {
            val options = ActivityOptions.makeBasic()
                .setLaunchDisplayId(vitureDisplayId)
                .toBundle()
            startActivity(launchIntent, options)
        } else {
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

        cursorNormX = (0.5f + (-deltaYaw * sensitivityX)).coerceIn(0f, 1f)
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
    private val onAppSelected: (String) -> Unit
) : Presentation(context, display) {

    private lateinit var rootFrame: FrameLayout
    private lateinit var cursorView: View
    private val appButtons = mutableListOf<Pair<View, String>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        rootFrame = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#08080C"))
        }

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val apps = listOf(
            "Netflix" to "com.netflix.mediaclient",
            "Disney+" to "com.disney.disneyplus",
            "Apple TV" to "com.apple.atve.androidtv.appletv",
            "Chrome" to "com.android.chrome"
        )

        apps.forEach { (label, pkg) ->
            val card = Button(context).apply {
                text = label
                textSize = 22f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#1E1E2E"))
                setPadding(64, 96, 64, 96)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(32, 32, 32, 32) }
                layoutParams = lp
            }
            appButtons.add(card to pkg)
            row.addView(card)
        }

        rootFrame.addView(
            row,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        cursorView = View(context).apply {
            setBackgroundColor(Color.parseColor("#FF3B5C"))
            elevation = 20f
        }
        rootFrame.addView(cursorView, FrameLayout.LayoutParams(36, 36))

        setContentView(rootFrame)
    }

    fun updateCursor(normX: Float, normY: Float) {
        if (!::rootFrame.isInitialized) return
        val x = (normX * rootFrame.width) - 18f
        val y = (normY * rootFrame.height) - 18f
        cursorView.x = x
        cursorView.y = y
    }

    fun triggerClick(normX: Float, normY: Float) {
        if (!::rootFrame.isInitialized) return
        val tapX = (normX * rootFrame.width).roundToInt()
        val tapY = (normY * rootFrame.height).roundToInt()

        val location = IntArray(2)
        for ((view, pkg) in appButtons) {
            view.getLocationOnScreen(location)
            val left = location[0]
            val top = location[1]
            val right = left + view.width
            val bottom = top + view.height

            if (tapX in left..right && tapY in top..bottom) {
                onAppSelected(pkg)
                break
            }
        }
    }
}
