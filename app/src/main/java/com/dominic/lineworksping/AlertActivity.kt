package com.dominic.lineworksping

import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.TypedValue
import android.view.View
import android.view.WindowManager
import android.view.animation.Animation
import android.view.animation.ScaleAnimation
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import com.dominic.lineworksping.databinding.ActivityAlertBinding
import java.lang.ref.WeakReference

/**
 * A deliberately loud, full-screen alert whose look is driven by the user's
 * settings: colour style, cycling speed, text size, vibration, and pulsing.
 * Shown over the lock screen via a notification's full-screen intent. Closes itself
 * after a minute so it can't drain the battery; the notification stays.
 */
class AlertActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAlertBinding
    private lateinit var settings: SettingsStore
    private var colorAnimator: ValueAnimator? = null
    private var vibrator: Vibrator? = null
    private val timeout = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = WeakReference(this)
        settings = SettingsStore(this)
        showOverLockScreen()
        binding = ActivityAlertBinding.inflate(layoutInflater)
        setContentView(binding.root)

        bindContent(intent)
        applyTextSize()
        binding.btnDismiss.setOnClickListener {
            Repeat.stop(this)
            finish()
        }
        binding.btnOpenChat.setOnClickListener { unlockThenOpenChat() }
        binding.btnSnoozeShort.setOnClickListener { snooze(Snooze.MINUTES_SHORT) }
        binding.btnSnoozeLong.setOnClickListener { snooze(Snooze.MINUTES_LONG) }
        binding.btnSnoozeSleep.setOnClickListener { snooze(Snooze.MINUTES_SLEEP) }

    }

    override fun onStart() {
        super.onStart()
        startEffects()
    }

    override fun onStop() {
        super.onStop()
        stopEffects()
    }

    /** Also restarts everything for a further message, so that one buzzes too. */
    private fun startEffects() {
        stopEffects()
        startColorCycle()
        if (settings.alertPulse) pulse(binding.alertTitle)
        if (settings.alertVibrate) startVibration()
        timeout.removeCallbacksAndMessages(null)
        timeout.postDelayed({ finish() }, TIMEOUT_MS)
    }

    private fun stopEffects() {
        colorAnimator?.cancel()
        vibrator?.cancel()
        binding.alertTitle.clearAnimation()
    }

    private fun clearPing() {
        NotificationManagerCompat.from(this)
            .cancel(intent.getStringExtra(EXTRA_TAG), intent.getIntExtra(EXTRA_ID, 0))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        bindContent(intent)
        startEffects()
    }

    private fun snooze(minutes: Int) {
        Snooze.pause(this, minutes)
        clearPing()
        val until = SettingsStore(this).snoozeUntil
        Toast.makeText(
            this,
            getString(R.string.snoozed_toast, Snooze.endTime(this, until)),
            Toast.LENGTH_LONG
        ).show()
        finish()
    }

    private fun bindContent(intent: Intent) {
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val text = intent.getStringExtra(EXTRA_TEXT).orEmpty()
        binding.alertTitle.text = title.ifBlank { getString(R.string.app_name) }
        val hidden = settings.hideTextWhenLocked && getSystemService(KeyguardManager::class.java).isDeviceLocked
        binding.alertText.text = if (hidden) getString(R.string.text_hidden) else text
        binding.alertText.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
        binding.btnOpenChat.visibility = if (openChatIntent() == null) View.GONE else View.VISIBLE
    }

    @Suppress("DEPRECATION")
    private fun openChatIntent(): PendingIntent? = intent.getParcelableExtra(EXTRA_OPEN_CHAT)

    private fun unlockThenOpenChat() {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (!keyguard.isKeyguardLocked) return openChat()
        keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = openChat()
        })
    }

    private fun openChat() {
        val chat = openChatIntent() ?: return
        clearPing()
        // Android 14+ blocks another app's PendingIntent unless the sender opts in.
        val options = if (Build.VERSION.SDK_INT >= 34) {
            ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            ).toBundle()
        } else {
            null
        }
        try {
            startIntentSender(chat.intentSender, null, 0, 0, 0, options)
        } catch (e: IntentSender.SendIntentException) {
            // The chat link expired, so at least open the app.
            chat.creatorPackage?.let { packageManager.getLaunchIntentForPackage(it) }?.let { startActivity(it) }
        }
        finish()
    }

    private fun applyTextSize() {
        val (titleSp, bodySp) = when (settings.alertTextSize) {
            1 -> 44f to 27f
            2 -> 54f to 33f
            else -> 34f to 22f
        }
        binding.alertTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, titleSp)
        binding.alertText.setTextSize(TypedValue.COMPLEX_UNIT_SP, bodySp)
    }

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun startColorCycle() {
        val colors: IntArray? = when (settings.alertColor) {
            1 -> intArrayOf( // warm
                0xFFFF1744.toInt(), 0xFFFF6D00.toInt(), 0xFFFFEA00.toInt(),
                0xFFFF3D00.toInt(), 0xFFFF1744.toInt()
            )
            2 -> intArrayOf( // cool
                0xFF2979FF.toInt(), 0xFF00E5FF.toInt(), 0xFF00E676.toInt(),
                0xFFD500F9.toInt(), 0xFF2979FF.toInt()
            )
            3 -> null // solid red, no cycling
            else -> intArrayOf( // rainbow
                0xFFFF1744.toInt(), 0xFFFF9100.toInt(), 0xFFFFEA00.toInt(),
                0xFF00E676.toInt(), 0xFF00B0FF.toInt(), 0xFFD500F9.toInt(),
                0xFFFF1744.toInt()
            )
        }

        if (colors == null) {
            binding.root.setBackgroundColor(0xFFFF1744.toInt())
            return
        }

        val duration = when (settings.alertSpeed) {
            0 -> 4200L
            2 -> 1100L
            else -> 2500L
        }
        colorAnimator = ValueAnimator.ofArgb(*colors).apply {
            this.duration = duration
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { binding.root.setBackgroundColor(it.animatedValue as Int) }
            start()
        }
    }

    private fun pulse(view: View) {
        val scale = ScaleAnimation(
            1f, 1.12f, 1f, 1.12f,
            Animation.RELATIVE_TO_SELF, 0.5f,
            Animation.RELATIVE_TO_SELF, 0.5f
        ).apply {
            duration = 450
            repeatCount = Animation.INFINITE
            repeatMode = Animation.REVERSE
        }
        view.startAnimation(scale)
    }

    private fun startVibration() {
        vibrator = getSystemService(Vibrator::class.java) ?: return
        val pattern = longArrayOf(0, 400, 250, 400, 250, 400)
        vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
    }

    override fun onDestroy() {
        super.onDestroy()
        timeout.removeCallbacksAndMessages(null)
    }

    companion object {
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_TEXT = "extra_text"
        private const val EXTRA_OPEN_CHAT = "extra_open_chat"
        private const val EXTRA_TAG = "extra_tag"
        private const val EXTRA_ID = "extra_id"
        private const val TIMEOUT_MS = 60_000L

        private var current: WeakReference<AlertActivity>? = null

        fun closeIfShowing() {
            current?.get()?.finish()
        }

        /** [tag] and [id] name the ping notification that belongs to this alert. */
        fun intent(
            context: Context, title: String, text: String,
            openChat: PendingIntent? = null, tag: String? = null, id: Int = 0
        ): Intent =
            Intent(context, AlertActivity::class.java)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_TEXT, text)
                .putExtra(EXTRA_OPEN_CHAT, openChat)
                .putExtra(EXTRA_TAG, tag)
                .putExtra(EXTRA_ID, id)
    }
}
