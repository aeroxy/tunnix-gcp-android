package wtf.oops.aero.tunnix

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import wtf.oops.aero.tunnix.core.Redact
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What the app, tunnix and the Cloud Shell setup said, for the log screen and for testers to share.
 * Everything passes through [Redact] first, and also goes to logcat.
 */
object EventLog {
    private const val MAX_LINES = 2000
    private val buffer = ArrayDeque<String>(MAX_LINES)
    private val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    fun info(tag: String, message: String) = add(Log.INFO, tag, message, null)

    fun warn(tag: String, message: String, error: Throwable? = null) = add(Log.WARN, tag, message, error)

    fun error(tag: String, message: String, error: Throwable? = null) = add(Log.ERROR, tag, message, error)

    @Synchronized
    fun clear() {
        buffer.clear()
        _lines.value = emptyList()
    }

    @Synchronized
    private fun add(priority: Int, tag: String, message: String, error: Throwable?) {
        val detail = error?.let { ": ${it.javaClass.simpleName}: ${it.message}" }.orEmpty()
        val text = Redact.logLine(message + detail)
        Log.println(priority, "Tunnix/$tag", text)
        val level = when (priority) {
            Log.ERROR -> 'E'
            Log.WARN -> 'W'
            else -> 'I'
        }
        if (buffer.size == MAX_LINES) buffer.removeFirst()
        buffer.addLast("${time.format(Date())} $level $tag: $text")
        _lines.value = buffer.toList()
    }
}
