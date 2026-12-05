package pl.cherryjuice.otc.debug

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.content.ClipData
import android.content.ClipboardManager
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val probe = HardwareProbe(packageManager)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (24 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }
        val log = TextView(this).apply {
            textSize = 14f
            setTextIsSelectable(true)
            text = probe.capabilities()
        }
        val sequential = Button(this).apply { text = "Test two sequential signatures" }
        val race = Button(this).apply { text = "Test concurrent signatures" }
        val copy = Button(this).apply { text = "Copy diagnostic report" }
        fun launch(concurrent: Boolean) {
            sequential.isEnabled = false
            race.isEnabled = false
            log.text = probe.capabilities() + "\n"
            worker.execute {
                fun report(line: String) = runOnUiThread { log.append(line + "\n") }
                try { probe.run(concurrent, ::report) }
                catch (e: Exception) { report("BLOCKED: ${e.javaClass.simpleName}: ${e.message}") }
                finally { runOnUiThread { sequential.isEnabled = true; race.isEnabled = true } }
            }
        }
        sequential.setOnClickListener { launch(false) }
        race.setOnClickListener { launch(true) }
        copy.setOnClickListener {
            getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("OTC debug report", log.text))
        }
        root.addView(TextView(this).apply { text = "OneTimeCash — hardware diagnostics only"; textSize = 22f })
        root.addView(sequential)
        root.addView(race)
        root.addView(copy)
        root.addView(ScrollView(this).apply { addView(log) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }
    override fun onDestroy() { worker.shutdown(); super.onDestroy() }
}
