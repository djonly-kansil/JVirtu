package com.example.runtime

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

/**
 * Fallback Stub Activity declared in Host AndroidManifest.xml.
 * Normally replaced at instantiation time by HostAppComponentFactory with the real Guest Activity;
 * if fallback runs, displays explicit error diagnostics instead of crashing silently.
 */
class StubActivityStandard : Activity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val token = intent?.getStringExtra(VirtualRuntimeManager.EXTRA_LAUNCH_TOKEN)
    val view =
      TextView(this).apply {
        setPadding(48, 96, 48, 48)
        text =
          "StubActivityStandard fallback reached.\n" +
            "Guest Activity was not substituted for token=$token.\n" +
            "Check Runtime Logs in JVirtu Host for details."
      }
    setContentView(view)
  }
}
