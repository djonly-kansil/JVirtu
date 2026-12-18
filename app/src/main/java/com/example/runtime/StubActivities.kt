package com.example.runtime

import android.app.Activity

/**
 * Pool of Host stub activities declared in AndroidManifest.xml so Guest Activities with
 * standard, singleTop, singleTask, or translucent launch modes map deterministically.
 */
class StubActivitySingleTop : Activity()

class StubActivitySingleTask1 : Activity()

class StubActivitySingleTask2 : Activity()

class StubActivityTranslucent : Activity()

object StubSlotSelector {
  const val LAUNCH_MODE_STANDARD = 0
  const val LAUNCH_MODE_SINGLE_TOP = 1
  const val LAUNCH_MODE_SINGLE_TASK = 2
  const val LAUNCH_MODE_SINGLE_INSTANCE = 3

  val ALL_STUB_CLASS_NAMES: Set<String> =
    setOf(
      StubActivityStandard::class.java.name,
      StubActivitySingleTop::class.java.name,
      StubActivitySingleTask1::class.java.name,
      StubActivitySingleTask2::class.java.name,
      StubActivityTranslucent::class.java.name,
    )

  fun selectStubClass(launchMode: Int, instanceId: String): Class<out Activity> =
    when (launchMode) {
      LAUNCH_MODE_SINGLE_TOP -> StubActivitySingleTop::class.java
      LAUNCH_MODE_SINGLE_TASK, LAUNCH_MODE_SINGLE_INSTANCE -> {
        if ((instanceId.hashCode() and 1) == 0) StubActivitySingleTask1::class.java
        else StubActivitySingleTask2::class.java
      }
      else -> StubActivityStandard::class.java
    }
}
