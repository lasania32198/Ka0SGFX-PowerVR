package dev.kaos.kaosgfx.bench

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.widget.Button
import android.widget.ImageView
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.util.Locale

class MainActivity : Activity() {

    private class Step(val key: String, val title: String, val backend: Int, val dir: String, val lib: String)

    private class Run {
        var finished = false
        var conn: ServiceConnection? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var output: TextView
    private lateinit var previews: LinearLayout
    private lateinit var runButton: Button
    private lateinit var systemCheck: CheckBox
    private lateinit var driverGroup: RadioGroup
    private var drivers: List<DriverEntry> = emptyList()
    private val results = LinkedHashMap<String, JSONObject>()
    private val titles = LinkedHashMap<String, String>()
    private var report = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        setContentView(ScrollView(this).apply { addView(root) })

        root.addView(TextView(this).apply {
            text = "PowerVR Bench"
            textSize = 26f
            setTypeface(typeface, Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "OpenGL ES vs Vulkan (custom driver)\n${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}"
            setPadding(0, pad / 4, 0, pad)
        })

        root.addView(TextView(this).apply {
            text = "Vulkan driver"
            setTypeface(typeface, Typeface.BOLD)
        })
        driverGroup = RadioGroup(this)
        drivers = DriverStore.available(this)
        drivers.forEachIndexed { i, d ->
            driverGroup.addView(RadioButton(this).apply {
                id = 1000 + i
                text = d.label
                isChecked = i == 0
            })
        }
        root.addView(driverGroup)
        if (drivers.isEmpty()) {
            root.addView(TextView(this).apply { text = "No driver zip bundled in this build." })
        }

        systemCheck = CheckBox(this).apply { text = "Also test the stock system Vulkan driver" }
        root.addView(systemCheck)

        runButton = Button(this).apply {
            text = "Run benchmark"
            setOnClickListener { startRun() }
        }
        root.addView(runButton)

        status = TextView(this).apply { setPadding(0, pad / 2, 0, pad / 2) }
        root.addView(status)

        previews = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(previews)

        output = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextIsSelectable(true)
        }
        root.addView(output)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Button(this).apply {
            text = "Copy"
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("benchmark", report))
                Toast.makeText(this@MainActivity, "Copied", Toast.LENGTH_SHORT).show()
            }
        })
        row.addView(Button(this).apply {
            text = "Share"
            setOnClickListener {
                val i = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, report)
                }
                startActivity(Intent.createChooser(i, "Share results"))
            }
        })
        root.addView(row)
    }

    private fun startRun() {
        runButton.isEnabled = false
        results.clear()
        titles.clear()
        output.text = ""
        report = ""
        previews.removeAllViews()
        filesDir.listFiles()?.filter { it.name.startsWith("frame_") || it.name == "partial.json" }?.forEach { it.delete() }

        val steps = mutableListOf(Step("gles", "OpenGL ES", 0, "", ""))
        if (drivers.isNotEmpty()) {
            val idx = (driverGroup.checkedRadioButtonId - 1000).coerceIn(0, drivers.size - 1)
            val d = drivers[idx]
            try {
                val (dir, lib) = DriverStore.install(this, d)
                steps.add(Step("vulkan-custom", "Vulkan custom (${d.label})", 1, dir, lib))
            } catch (t: Throwable) {
                results["vulkan-custom"] = JSONObject().put("error", "driver install failed: $t")
                titles["vulkan-custom"] = "Vulkan custom (${d.label})"
            }
        }
        if (systemCheck.isChecked) steps.add(Step("vulkan-system", "Vulkan system driver", 2, "", ""))
        runNext(steps, 0)
    }

    private fun runNext(steps: List<Step>, i: Int) {
        if (i >= steps.size) {
            status.text = "Done."
            report = buildReport()
            output.text = report
            showPreviews()
            runButton.isEnabled = true
            return
        }
        val s = steps[i]
        titles[s.key] = s.title
        status.text = "Running ${s.title} (${i + 1}/${steps.size})… keep the screen on"
        runBackend(s) { json ->
            var parsed = try {
                JSONObject(json)
            } catch (t: Throwable) {
                JSONObject().put("error", "bad result: $json")
            }
            if (parsed.optString("error").isNotEmpty()) {
                // The run failed or the process died: keep whatever was measured before that.
                val partial = File(filesDir, "partial.json")
                if (partial.exists()) {
                    try {
                        val p = JSONObject(partial.readText())
                        p.put("error", parsed.optString("error") + " (during ${p.optString("crashedIn")})")
                        parsed = p
                    } catch (_: Exception) {
                    }
                }
            }
            partialCleanup()
            results[s.key] = parsed
            report = buildReport()
            output.text = report
            runNext(steps, i + 1)
        }
    }

    private fun runBackend(step: Step, done: (String) -> Unit) {
        val run = Run()
        val timeout = Runnable { finish(run, errorJson("timed out after 150 s"), done) }

        val reply = Messenger(object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(msg: Message) {
                if (msg.what == Proto.MSG_RESULT) {
                    main.removeCallbacks(timeout)
                    finish(run, msg.data.getString("json") ?: errorJson("empty result"), done)
                }
            }
        })

        run.conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                val msg = Message.obtain(null, Proto.MSG_RUN)
                msg.replyTo = reply
                msg.data = Bundle().apply {
                    putInt("backend", step.backend)
                    putString("driverDir", step.dir)
                    putString("driverName", step.lib)
                    putInt("frames", FRAMES)
                }
                try {
                    Messenger(binder).send(msg)
                } catch (t: Throwable) {
                    main.removeCallbacks(timeout)
                    finish(run, errorJson("could not start: $t"), done)
                }
            }

            override fun onServiceDisconnected(name: ComponentName) {
                main.removeCallbacks(timeout)
                finish(run, errorJson("the benchmark process crashed (driver or GPU fault)"), done)
            }
        }
        bindService(Intent(this, BenchService::class.java), run.conn!!, Context.BIND_AUTO_CREATE)
        main.postDelayed(timeout, 150_000)
    }

    private fun finish(run: Run, json: String, done: (String) -> Unit) {
        if (run.finished) return
        run.finished = true
        try {
            run.conn?.let { unbindService(it) }
        } catch (_: Exception) {
        }
        done(json)
    }

    private fun partialCleanup() {
        File(filesDir, "partial.json").delete()
    }

    private fun loadFrame(key: String): ByteArray? {
        val f = File(filesDir, "frame_$key.rgba")
        return if (f.exists() && f.length() == (W * H * 4).toLong()) f.readBytes() else null
    }

    private fun diffPercent(a: ByteArray, b: ByteArray): Double {
        var n = 0
        val px = a.size / 4
        for (i in 0 until px) {
            val o = i * 4
            if (Math.abs((a[o].toInt() and 255) - (b[o].toInt() and 255)) > 8 ||
                Math.abs((a[o + 1].toInt() and 255) - (b[o + 1].toInt() and 255)) > 8 ||
                Math.abs((a[o + 2].toInt() and 255) - (b[o + 2].toInt() and 255)) > 8
            ) n++
        }
        return n * 100.0 / px
    }

    /** Compares each Vulkan frame with the OpenGL ES frame of the same scene and camera. */
    private fun crossImageReport(): String {
        val gl = loadFrame("gles") ?: return ""
        val sb = StringBuilder()
        for (key in listOf("vulkan-custom", "vulkan-system")) {
            val v = loadFrame(key) ?: continue
            val d = diffPercent(gl, v)
            val name = if (key == "vulkan-custom") "Vulkan custom" else "Vulkan system"
            sb.append(String.format(Locale.US, "3D image, %s vs GLES: %.2f%% pixels differ%s\n", name, d,
                if (d < 1.0) " (same picture)" else " (DIFFERENT)"))
        }
        return sb.toString()
    }

    private fun showPreviews() {
        previews.removeAllViews()
        val pad = (8 * resources.displayMetrics.density).toInt()
        for ((key, title) in listOf("gles" to "OpenGL ES", "vulkan-custom" to "Vulkan custom", "vulkan-system" to "Vulkan system")) {
            val bytes = loadFrame(key) ?: continue
            val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
            val scaled = Bitmap.createScaledBitmap(bmp, W / 3, H / 3, true)
            previews.addView(TextView(this).apply {
                text = "3D scene: $title"
                setPadding(0, pad, 0, 0)
            })
            previews.addView(ImageView(this).apply {
                setImageBitmap(scaled)
                adjustViewBounds = true
            })
        }
    }

    private fun errorJson(msg: String) = JSONObject().put("error", msg).toString()

    private fun findTest(j: JSONObject?, id: String): JSONObject? {
        val arr = j?.optJSONArray("tests") ?: return null
        for (i in 0 until arr.length()) {
            val t = arr.getJSONObject(i)
            if (t.optString("id") == id) return t
        }
        return null
    }

    private fun buildReport(): String {
        val sb = StringBuilder()
        val l = Locale.US
        sb.append("PowerVR Bench ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n")
        sb.append("1280x720 offscreen, ${FRAMES} frames per test (GPU-synced)\n\n")

        for ((key, j) in results) {
            val title = titles[key] ?: key
            sb.append("$title\n")
            if (j.has("device")) sb.append("  ${j.optString("device")}\n  ${j.optString("api")}\n")
            val feat = j.optJSONObject("features")
            if (feat != null) {
                sb.append("  multiDrawIndirect=${feat.optBoolean("multiDrawIndirect")}  drawIndirectFirstInstance=${feat.optBoolean("drawIndirectFirstInstance")}\n")
            }
            val err = j.optString("error", "")
            if (err.isNotEmpty()) sb.append("  FAILED: $err\n")
        }
        sb.append("\n")

        val gl = results["gles"]
        val ids = listOf("fill", "alu", "tex", "geom", "draws", "scene", "scene_ind1", "scene_mdi", "scene_mdi_fi")
        val ratios = mutableMapOf<String, MutableList<Double>>()

        for (id in ids) {
            val any = results.values.firstNotNullOfOrNull { findTest(it, id) } ?: continue
            sb.append(any.optString("label")).append("\n")
            val glT = findTest(gl, if (id.startsWith("scene")) "scene" else id)
            for ((key, j) in results) {
                val t = findTest(j, id) ?: continue
                val name = when (key) {
                    "gles" -> "GLES"
                    "vulkan-custom" -> "VK-custom"
                    else -> "VK-system"
                }
                if (t.has("skipped")) {
                    sb.append(String.format(l, "  %-9s skipped: %s\n", name, t.optString("skipped")))
                    continue
                }
                val avg = t.optDouble("avg")
                sb.append(
                    String.format(
                        l, "  %-9s %7.2f ms %6.1f fps  p95 %6.2f  cpu %6.2f",
                        name, avg, 1000.0 / avg, t.optDouble("p95"), t.optDouble("cpu")
                    )
                )
                if (key != "gles" && glT != null) {
                    val r = avg / glT.optDouble("avg")
                    sb.append(String.format(l, "  %+.0f%%", (r - 1.0) * 100.0))
                    if (id == "scene") ratios.getOrPut(key) { mutableListOf() }.add(r) else if (!id.startsWith("scene")) ratios.getOrPut(key) { mutableListOf() }.add(r)
                }
                if (t.has("diff")) {
                    val d = t.optDouble("diff")
                    sb.append(if (d < 0.5) "  image OK" else String.format(l, "  IMAGE WRONG (%.1f%% pixels differ)", d))
                }
                sb.append("\n")
            }
            sb.append("\n")
        }

        for ((key, rs) in ratios) {
            if (rs.isEmpty()) continue
            val geo = Math.exp(rs.sumOf { Math.log(it) } / rs.size)
            val name = if (key == "vulkan-custom") "Vulkan custom" else "Vulkan system"
            val verdict = if (geo < 1.0) "faster" else "slower"
            sb.append(String.format(l, "%s vs GLES overall: %.0f%% %s (geometric mean of frame time)\n", name,
                Math.abs(geo - 1.0) * 100.0, verdict))
        }
        val cross = crossImageReport()
        if (cross.isNotEmpty()) sb.append("\n").append(cross)
        sb.append("\nNegative % = Vulkan faster than OpenGL ES. cpu = time spent recording and submitting.\n")
        return sb.toString()
    }

    companion object {
        private const val FRAMES = 120
        private const val W = 1280
        private const val H = 720
    }
}
