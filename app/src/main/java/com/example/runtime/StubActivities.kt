package com.example.runtime

import android.app.Activity

/**
 * Pool of Host stub activities declared in AndroidManifest.xml so Guest Activities with
 * standard, singleTop, singleTask, or translucent launch modes map deterministically by slotIndex.
 */
class StubActivityStandard2 : Activity()

class StubActivitySingleTop : Activity()

class StubActivitySingleTop2 : Activity()

class StubActivitySingleTask1 : Activity()

class StubActivitySingleTask2 : Activity()

class StubActivitySingleTask3 : Activity()

class StubActivitySingleTask4 : Activity()

class StubActivityTranslucent : Activity()

object StubSlotSelector {
  const val LAUNCH_MODE_STANDARD = 0
  const val LAUNCH_MODE_SINGLE_TOP = 1
  const val LAUNCH_MODE_SINGLE_TASK = 2
  const val LAUNCH_MODE_SINGLE_INSTANCE = 3

  val ALL_STUB_CLASS_NAMES: Set<String> =
    setOf(
      StubActivityStandard::class.java.name,
      StubActivityStandard2::class.java.name,
      StubActivitySingleTop::class.java.name,
      StubActivitySingleTop2::class.java.name,
      StubActivitySingleTask1::class.java.name,
      StubActivitySingleTask2::class.java.name,
      StubActivitySingleTask3::class.java.name,
      StubActivitySingleTask4::class.java.name,
      StubActivityTranslucent::class.java.name,
    )

  private val standardSlots =
    arrayOf(StubActivityStandard::class.java, StubActivityStandard2::class.java)
  private val singleTopSlots =
    arrayOf(StubActivitySingleTop::class.java, StubActivitySingleTop2::class.java)
  private val singleTaskSlots =
    arrayOf(
      StubActivitySingleTask1::class.java,
      StubActivitySingleTask2::class.java,
      StubActivitySingleTask3::class.java,
      StubActivitySingleTask4::class.java,
    )

  fun selectStubClass(launchMode: Int, slotIndex: Int): Class<out Activity> {
    val safeSlot = slotIndex.coerceAtLeast(0)
    return when (launchMode) {
      LAUNCH_MODE_SINGLE_TOP -> singleTopSlots[safeSlot % singleTopSlots.size]
      LAUNCH_MODE_SINGLE_TASK, LAUNCH_MODE_SINGLE_INSTANCE ->
        singleTaskSlots[safeSlot % singleTaskSlots.size]
      else -> standardSlots[safeSlot % standardSlots.size]
    }
  }

  fun selectStubClass(launchMode: Int, instanceId: String): Class<out Activity> =
    selectStubClass(launchMode, (instanceId.hashCode() and 0x7FFFFFFF))
}
