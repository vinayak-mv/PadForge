package dev.padforge

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.hardware.*
import android.media.AudioManager
import android.os.*
import android.net.Uri
import android.view.*
import android.webkit.*
import android.widget.Button
import android.widget.FrameLayout
import com.google.zxing.BarcodeFormat
import com.google.zxing.ResultPoint
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import org.json.JSONObject
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.net.*
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.*

class MainActivity : Activity(), SensorEventListener {
    private lateinit var web: WebView
    private lateinit var root: FrameLayout
    private var scanner: DecoratedBarcodeView? = null
    private var scanOverlay: FrameLayout? = null
    private var pendingMicAction: String? = null
    private val sensors by lazy { requireNotNull(getSystemService(SensorManager::class.java)) }
    private val motor by lazy { requireNotNull(getSystemService(Vibrator::class.java)) }
    private val worker = Executors.newSingleThreadExecutor()
    private var upload: ValueCallback<Array<Uri>>? = null
    private var export = ""
    private var link: Link? = null
    @Volatile private var active = false
    @Volatile private var angle = Double.NaN
    @Volatile private var rumbleEnabled = false
    private val matrix = FloatArray(9)
    private val paddleInputs by lazy { PaddleInputs(requireNotNull(getSystemService(AudioManager::class.java))) }
    private val paddles by lazy {
        AcousticPaddles(paddleInputs, sensors, getPreferences(MODE_PRIVATE),
            { message -> call("paddleStatus", JSONObject.quote(message)) },
            { side -> call("frameTap", side.toString()) },
            { channels, route, gains -> call("micChannels", "${JSONArray(channels)},${JSONObject.quote(route)},${JSONArray(gains)}") },
            { levels -> call("micLevels", levels.joinToString(",", "[", "]")) },
            { stage -> call("micStage", stage.toString()) })
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        web = WebView(this)
        root = FrameLayout(this)
        root.addView(web, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            blockNetworkLoads = true
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                upload?.onReceiveValue(null)
                upload = cb
                startActivityForResult(p.createIntent(), 1)
                return true
            }
        }
        web.addJavascriptInterface(Bridge(), "Phone")
        web.loadUrl("file:///android_asset/index.html")
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request == 1) {
            upload?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data))
            upload = null
        } else if (request == 2 && result == RESULT_OK) {
            data?.data?.let { uri ->
                runCatching { contentResolver.openOutputStream(uri)?.use { it.write(export.toByteArray()) } }
                    .onFailure { android.widget.Toast.makeText(this, "Export failed", 0).show() }
            }
        }
    }

    @Deprecated("WebView handles keymap navigation first")
    override fun onBackPressed() {
        if (scanOverlay != null) {
            closeScanner()
            return
        }
        web.evaluateJavascript("window.goBack?.()") { handled ->
            if (handled != "true") finish()
        }
    }

    inner class Bridge {
        @JavascriptInterface fun scan() = runOnUiThread {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                openScanner()
            } else requestPermissions(arrayOf(Manifest.permission.CAMERA), 4)
        }
        @JavascriptInterface fun micAction(action: String) = runOnUiThread {
            if (action == "stop") {
                pendingMicAction = null
                paddles.stop()
                return@runOnUiThread
            }
            if (action !in listOf("meters", "grip", "test")) return@runOnUiThread
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                paddles.action(action)
            } else {
                pendingMicAction = action
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 3)
            }
        }
        @JavascriptInterface fun listMicInputs() = runOnUiThread {
            val devices = JSONArray()
            for (device in paddleInputs.devices()) {
                devices.put(JSONObject().put("id", device.id).put("name", paddleInputs.label(device)))
            }
            val preferred = paddles.inputPreferences()
            call("micInputs", "$devices,${preferred.primary},${JSONObject.quote(preferred.source.name)}," +
                "${preferred.secondary},${JSONObject.quote(preferred.channels.name)}")
        }
        @JavascriptInterface fun configureMicInput(id: Int, source: String, secondId: Int, channelFormat: String) = runOnUiThread {
            paddles.configureInput(id, secondId, source, channelFormat)
        }
        @JavascriptInterface fun mapMicChannels(left: Int, right: Int) {
            paddles.mapChannels(left, right)
        }
        @JavascriptInterface fun setMicGain(channel: Int, decibels: Int) {
            paddles.setChannelGain(channel, decibels)
        }
        @JavascriptInterface fun listenPaddles(enabled: Boolean) = runOnUiThread {
            if (!enabled || !active) paddles.stop()
            else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) paddles.listen()
            else call("paddleStatus", JSONObject.quote("Calibrate to grant microphone permission."))
        }
        @JavascriptInterface fun orient(mode: String) {
            runOnUiThread {
                requestedOrientation = if (mode == "landscape")
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }
        @JavascriptInterface fun keepAwake(enabled: Boolean) {
            runOnUiThread { web.keepScreenOn = enabled }
        }
        @JavascriptInterface fun tilt() = angle.toString()
        @JavascriptInterface fun allowRumble(enabled: Boolean) { rumbleEnabled = enabled }
        @JavascriptInterface fun mutePaddles() { paddles.mute(220) }
        @JavascriptInterface fun tap() = vibrate(24, 95)
        @JavascriptInterface fun save(json: String) {
            export = json
            runOnUiThread {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_TITLE, "PadForge.json")
                }, 2)
            }
        }
        @JavascriptInterface fun connect(ip: String, hex: String) {
            worker.execute {
                closeLink()
                if (active) runCatching { link = Link(ip, hex) }.onFailure { status("Connection failed") }
            }
        }
        @JavascriptInterface fun send(hex: String) {
            if (!active || hex.length != 46) return
            val queued = SystemClock.elapsedRealtime()
            worker.execute {
                if (active && SystemClock.elapsedRealtime() - queued < 100) {
                    runCatching { link?.send(decode(hex)) }.onFailure { closeLink(); status("Network error") }
                }
            }
        }
        @JavascriptInterface fun stop() { worker.execute { closeLink() } }
        @JavascriptInterface fun poll() = enqueue { it.poll() }
        @JavascriptInterface fun finishTransfer(id: String, accepted: Boolean) {
            val revision = id.toLongOrNull()?.toInt() ?: return
            enqueue { it.finishTransfer(revision, accepted) }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grants: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grants)
        val allowed = grants.firstOrNull() == PackageManager.PERMISSION_GRANTED
        if (requestCode == 3) {
            val action = pendingMicAction
            pendingMicAction = null
            if (allowed && action != null) paddles.action(action)
            else if (!allowed) call("paddleStatus", JSONObject.quote("Microphone permission denied."))
        } else if (requestCode == 4) {
            if (allowed) openScanner() else scannerError("Camera permission denied. Use Enter IP to pair.")
        }
    }

    private fun scannerError(message: String) {
        closeScanner()
        call("scanError", JSONObject.quote(message))
    }
    private fun openScanner() {
        if (isFinishing || scanOverlay != null) return
        runCatching {
            val overlay = FrameLayout(this).apply { setBackgroundColor(android.graphics.Color.BLACK) }
            scanOverlay = overlay
            val view = DecoratedBarcodeView(this)
            scanner = view
            view.barcodeView.decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
            view.setStatusText("Scan the pairing code on PadForge Desktop")
            view.barcodeView.addStateListener(object : CameraPreview.StateListener {
                override fun previewSized() {}
                override fun previewStarted() {}
                override fun previewStopped() {}
                override fun cameraClosed() {}
                override fun cameraError(error: Exception) {
                    if (scanner === view) scannerError("Camera unavailable. Use Enter IP to pair.")
                }
            })
            view.decodeContinuous(object : BarcodeCallback {
                override fun barcodeResult(result: BarcodeResult) {
                    if (scanner !== view) return
                    closeScanner()
                    call("scanResult", JSONObject.quote(result.text))
                }
                override fun possibleResultPoints(points: List<ResultPoint>) {}
            })
            overlay.addView(view, FrameLayout.LayoutParams(-1, -1))
            val cancel = Button(this).apply { text = "Cancel"; setOnClickListener { closeScanner() } }
            overlay.addView(cancel, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
            root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
            view.resume()
        }.onFailure { scannerError("Could not start the camera. Use Enter IP to pair.") }
    }
    private fun closeScanner() {
        val previous = scanner
        scanner = null
        runCatching { previous?.pause() }
        scanOverlay?.let { root.removeView(it) }
        scanOverlay = null
    }

    private fun call(name: String, args: String) = web.post {
        if (!isDestroyed) web.evaluateJavascript("window.$name?.($args)", null)
    }
    private fun status(message: String) = call("linkStatus", JSONObject.quote(message))
    private fun enqueue(action: (Link) -> Unit) {
        if (!active) return
        worker.execute {
            if (active) link?.let { runCatching { action(it) }.onFailure { closeLink(); status("Network error") } }
        }
    }
    private fun decode(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun vibrate(ms: Long, intensity: Int) {
        if (active && intensity > 0) {
            paddles.mute(ms + 140)
            motor.vibrate(VibrationEffect.createOneShot(ms, intensity))
        }
    }
    private fun closeLink() {
        link?.let {
            runCatching { it.send(ByteArray(23)) }
            it.socket.close()
        }
        link = null
    }

    private inner class Link(ip: String, hex: String) {
        private val key = SecretKeySpec(decode(hex), "AES")
        private val salt = SecureRandom().nextInt()
        private var seq = System.currentTimeMillis() * 1000
        private val started = seq
        private var latest = 0L
        private var lastStatus = 0L
        private var lastAck = 0L
        private var lastBuzz = 0L
        private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val socket = DatagramSocket().apply {
            connect(InetAddress.getByName(ip), 47982)
            soTimeout = 2
        }
        private var revision = 0
        private var chunkIndex = 0
        private var chunkCount = 0
        private var importing = false
        private val incoming = ByteArrayOutputStream()

        fun poll() {
            if (importing) return
            send(ByteBuffer.allocate(6).putInt(revision).putShort(chunkIndex.toShort()).array())
        }

        fun finishTransfer(id: Int, accepted: Boolean) {
            if (id != revision || !importing) return
            chunkIndex = chunkCount + if (accepted) 0 else 1
            importing = false
        }

        private fun readKeymap(state: ByteArray) {
            if (state.size < 11 || importing) return
            val cursor = ByteBuffer.wrap(state)
            cursor.position(2)
            val id = cursor.int
            val index = cursor.short.toInt()
            val count = cursor.short.toInt()
            if (count !in 1..73 || index !in 0 until count) return
            if (id != revision) {
                if (index != 0) return
                revision = id
                chunkIndex = 0
                chunkCount = count
                incoming.reset()
            }
            if (index != chunkIndex || count != chunkCount) return
            incoming.write(state, 10, state.size - 10)
            chunkIndex++
            if (chunkIndex == count) {
                importing = true
                val json = incoming.toString("UTF-8")
                call("keymapReceived", "${revision.toLong() and 0xffffffffL},${JSONObject.quote(json)}")
            }
        }

        fun send(frame: ByteArray) {
            val nonce = ByteBuffer.allocate(12).putLong(++seq).putInt(salt).array()
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
            val bytes = nonce + cipher.doFinal(frame)
            socket.send(DatagramPacket(bytes, bytes.size))
            val now = SystemClock.elapsedRealtime()
            val reply = DatagramPacket(ByteArray(1024), 1024)
            try {
                socket.receive(reply)
                val input = ByteBuffer.wrap(reply.data)
                val raw = input.long
                val id = raw and Long.MAX_VALUE
                if (reply.length in 30..938 && raw < 0 && id > started && id > latest && id <= seq && input.int == salt) {
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, reply.data, 0, 12))
                    val state = cipher.doFinal(reply.data, 12, reply.length - 12)
                    if (frame.size == 6) readKeymap(state)
                    latest = id
                    lastAck = now
                    if (now - lastStatus > 400) {
                        status(if (state[1].toInt() == 1) "Xbox connected" else "Keyboard + mouse")
                        lastStatus = now
                    }
                    if (rumbleEnabled && frame.size == 23 && now - lastBuzz > 65 && state[0].toInt() != 0) {
                        vibrate(80, state[0].toInt() and 255)
                        lastBuzz = now
                    }
                }
            } catch (_: SocketTimeoutException) {
                // A later frame can acknowledge this one.
            } catch (_: javax.crypto.AEADBadTagException) { }
            if (now - lastAck > 800 && now - lastStatus > 500) {
                status("No reply")
                lastStatus = now
            }
        }
    }

    override fun onResume() {
        super.onResume()
        active = true
        window.decorView.systemUiVisibility = 5894
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)
        sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
    }
    override fun onPause() {
        active = false
        closeScanner()
        sensors.unregisterListener(this)
        worker.execute { closeLink() }
        paddles.stop()
        web.evaluateJavascript("window.linkSuspended?.()", null)
        super.onPause()
    }
    override fun onDestroy() {
        paddles.close()
        web.destroy()
        worker.shutdown()
        super.onDestroy()
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    override fun onSensorChanged(event: SensorEvent) {
        val gravity = if (event.sensor.type == Sensor.TYPE_GRAVITY) event.values else {
            SensorManager.getRotationMatrixFromVector(matrix, event.values)
            floatArrayOf(matrix[6], matrix[7])
        }
        val sign = if (windowManager.defaultDisplay.rotation == Surface.ROTATION_270) -1 else 1
        angle = Math.toDegrees(atan2(sign * gravity[1].toDouble(), sign * gravity[0].toDouble()))
    }
}
