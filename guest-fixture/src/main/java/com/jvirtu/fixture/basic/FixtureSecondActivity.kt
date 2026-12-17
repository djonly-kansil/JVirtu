package com.jvirtu.fixture.basic

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class FixtureSecondActivity : Activity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    val payload = intent.getStringExtra(EXTRA_PAYLOAD) ?: "(none)"
    val counterAtLaunch = intent.getIntExtra(EXTRA_COUNTER, -1)

    val root = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setBackgroundColor(Color.parseColor("#0F172A"))
      setPadding(48, 72, 48, 48)
    }

    val titleView = TextView(this).apply {
      text = getString(R.string.fixture_second_title)
      setTextColor(Color.parseColor("#38BDF8"))
      textSize = 22f
    }

    val bodyView = TextView(this).apply {
      text = buildString {
        appendLine("Package: $packageName")
        appendLine("Payload from Activity 1: $payload")
        appendLine("Counter passed: $counterAtLaunch")
        appendLine("Press Back or tap Return to send RESULT_OK back to FixtureMainActivity.")
      }
      setTextColor(Color.parseColor("#E2E8F0"))
      textSize = 14f
      setPadding(0, 24, 0, 32)
    }

    val returnButton = Button(this).apply {
      text = "Return Result & Finish"
      gravity = Gravity.CENTER
      setOnClickListener {
        val result = Intent().apply {
          putExtra(EXTRA_RESULT_MSG, "Returned from SecondActivity at ${System.currentTimeMillis()}")
        }
        setResult(RESULT_OK, result)
        finish()
      }
    }

    root.addView(titleView)
    root.addView(bodyView)
    root.addView(returnButton)
    setContentView(root)
  }

  companion object {
    const val EXTRA_PAYLOAD = "extra_payload"
    const val EXTRA_COUNTER = "extra_counter"
    const val EXTRA_RESULT_MSG = "extra_result_msg"
  }
}
