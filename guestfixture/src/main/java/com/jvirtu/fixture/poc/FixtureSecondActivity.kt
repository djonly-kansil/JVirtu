package com.jvirtu.fixture.poc

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.TextView

class FixtureSecondActivity : Activity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContentView(R.layout.activity_fixture_second)

    val counter = intent.getIntExtra(FixtureMainActivity.EXTRA_COUNTER, -1)
    val note = intent.getStringExtra(FixtureMainActivity.EXTRA_NOTE) ?: "(none)"

    findViewById<TextView>(R.id.secondTitleText).text = getString(R.string.second_screen_title)
    findViewById<TextView>(R.id.secondPayloadText).text =
      buildString {
        appendLine("Activity: ${javaClass.name}")
        appendLine("Context Pkg: $packageName")
        appendLine("Intent Counter: $counter")
        append("Intent Note: $note")
      }

    findViewById<Button>(R.id.backToMainButton).setOnClickListener { finish() }
  }
}
