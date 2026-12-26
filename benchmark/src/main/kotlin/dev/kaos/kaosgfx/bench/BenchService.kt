package dev.kaos.kaosgfx.bench

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import org.json.JSONObject

/**
 * Runs one backend per process (android:process=":bench"). The process is killed on unbind so every
 * run starts clean, and a driver crash only takes this process down, not the UI.
 */
class BenchService : Service() {

    private val handler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            if (msg.what != Proto.MSG_RUN) return
            val data = msg.data
            val reply = msg.replyTo ?: return
            val hookDir = applicationInfo.nativeLibraryDir
            Thread {
                val json = try {
                    Native.run(
                        data.getInt("backend"),
                        hookDir,
                        data.getString("driverDir") ?: "",
                        data.getString("driverName") ?: "",
                        data.getInt("frames"),
                        filesDir.absolutePath
                    )
                } catch (t: Throwable) {
                    JSONObject().put("error", t.toString()).toString()
                }
                val out = Message.obtain(null, Proto.MSG_RESULT)
                out.data = Bundle().apply { putString("json", json) }
                try {
                    reply.send(out)
                } catch (_: Exception) {
                }
            }.start()
        }
    }

    private val messenger = Messenger(handler)

    override fun onBind(intent: Intent?): IBinder? = messenger.binder

    override fun onDestroy() {
        super.onDestroy()
        Process.killProcess(Process.myPid())
    }
}
