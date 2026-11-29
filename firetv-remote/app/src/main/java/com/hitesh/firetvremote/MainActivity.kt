package com.hitesh.firetvremote

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var tv: FireTvConnection
    private lateinit var ipField: EditText
    private lateinit var statusText: TextView
    private lateinit var statusDot: View
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("remote", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        tv = FireTvConnection(filesDir.resolve("adb"))

        ipField = findViewById(R.id.ipField)
        statusText = findViewById(R.id.statusText)
        statusDot = findViewById(R.id.statusDot)

        ipField.setText(prefs.getString("ip", ""))
        ipField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) { connect(); true } else false
        }
        findViewById<Button>(R.id.connectBtn).setOnClickListener { connect() }

        val help = findViewById<TextView>(R.id.helpText)
        findViewById<TextView>(R.id.helpBtn).setOnClickListener {
            help.visibility = if (help.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        if (prefs.getString("ip", "").isNullOrEmpty()) help.visibility = View.VISIBLE

        // Tap-only keys
        tapKey(R.id.btnOk, K_CENTER)
        tapKey(R.id.btnBack, K_BACK)
        tapKey(R.id.btnHome, K_HOME)
        tapKey(R.id.btnMenu, K_MENU)
        tapKey(R.id.btnPlay, K_PLAY_PAUSE)
        tapKey(R.id.btnRew, K_REWIND)
        tapKey(R.id.btnFf, K_FAST_FORWARD)
        tapKey(R.id.btnMute, K_MUTE)

        // Keys that repeat while held
        holdKey(R.id.btnUp, K_UP)
        holdKey(R.id.btnDown, K_DOWN)
        holdKey(R.id.btnLeft, K_LEFT)
        holdKey(R.id.btnRight, K_RIGHT)
        holdKey(R.id.btnVolUp, K_VOL_UP)
        holdKey(R.id.btnVolDown, K_VOL_DOWN)

        findViewById<Button>(R.id.btnPower).apply {
            setOnClickListener { buzz(it); tv.key(K_SLEEP, onError = ::onCommandError) }
            setOnLongClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                tv.key(K_WAKEUP, onError = ::onCommandError)
                toast("Waking TV")
                true
            }
        }
        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            buzz(it)
            tv.shell("am start -a android.settings.SETTINGS", onError = ::onCommandError)
        }
        findViewById<Button>(R.id.btnKeyboard).setOnClickListener { buzz(it); showKeyboard() }

        if (!prefs.getString("ip", "").isNullOrEmpty()) connect()
    }

    private fun connect() {
        val ip = ipField.text.toString().trim()
        if (!ip.matches(Regex("""\d{1,3}(\.\d{1,3}){3}"""))) {
            toast("Enter the Fire TV's IP address")
            return
        }
        prefs.edit().putString("ip", ip).apply()
        hideIme()
        setStatus("Connecting to $ip… (accept the prompt on the TV)", R.color.accent)
        tv.connect(ip) { result ->
            result.onSuccess { model ->
                setStatus("Connected · $model", R.color.ok)
                findViewById<TextView>(R.id.helpText).visibility = View.GONE
            }
            result.onFailure { e ->
                setStatus("Couldn't connect: ${e.message ?: e.javaClass.simpleName}", R.color.bad)
            }
        }
    }

    private fun onCommandError(e: Throwable) {
        setStatus("Disconnected · tap Connect (${e.message ?: "error"})", R.color.bad)
    }

    private fun tapKey(id: Int, code: Int) {
        findViewById<Button>(id).setOnClickListener {
            buzz(it)
            tv.key(code, onError = ::onCommandError)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun holdKey(id: Int, code: Int) {
        val btn = findViewById<Button>(id)
        val repeater = object : Runnable {
            override fun run() {
                tv.key(code, maxQueue = 2, onError = ::onCommandError)
                handler.postDelayed(this, REPEAT_MS)
            }
        }
        btn.setOnTouchListener { v, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    buzz(v)
                    tv.key(code, onError = ::onCommandError)
                    handler.postDelayed(repeater, FIRST_REPEAT_MS)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    handler.removeCallbacks(repeater)
                    if (ev.action == MotionEvent.ACTION_UP) v.performClick()
                }
            }
            true
        }
    }

    private fun showKeyboard() {
        val input = EditText(this).apply {
            hint = "Text to type on the TV"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val wrapper = android.widget.FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle("Type on TV")
            .setMessage("First select a search box on the TV, then type here.")
            .setView(wrapper)
            .setPositiveButton("Send + Enter") { _, _ ->
                tv.typeText(input.text.toString(), ::onCommandError)
                tv.key(K_ENTER, maxQueue = 10, onError = ::onCommandError)
            }
            .setNeutralButton("Send") { _, _ ->
                tv.typeText(input.text.toString(), ::onCommandError)
            }
            .setNegativeButton("Cancel", null)
            .show()
        input.requestFocus()
        handler.postDelayed({
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }, 200)
    }

    private fun setStatus(text: String, colorRes: Int) {
        statusText.text = text
        val c = getColor(colorRes)
        statusText.setTextColor(if (colorRes == R.color.ok) getColor(R.color.text) else c)
        statusDot.backgroundTintList = ColorStateList.valueOf(c)
    }

    private fun buzz(v: View) = v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)

    private fun hideIme() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(ipField.windowToken, 0)
        ipField.clearFocus()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        tv.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val FIRST_REPEAT_MS = 450L
        private const val REPEAT_MS = 160L

        // Android key codes understood by Fire OS
        const val K_HOME = 3
        const val K_BACK = 4
        const val K_UP = 19
        const val K_DOWN = 20
        const val K_LEFT = 21
        const val K_RIGHT = 22
        const val K_CENTER = 23
        const val K_VOL_UP = 24
        const val K_VOL_DOWN = 25
        const val K_ENTER = 66
        const val K_MENU = 82
        const val K_PLAY_PAUSE = 85
        const val K_REWIND = 89
        const val K_FAST_FORWARD = 90
        const val K_MUTE = 164
        const val K_SLEEP = 223
        const val K_WAKEUP = 224
    }
}
