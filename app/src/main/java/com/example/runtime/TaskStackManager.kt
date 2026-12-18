package com.example.runtime

import java.util.concurrent.ConcurrentHashMap

data class TaskStackEntry(
  val instanceId: String,
  val activityClassName: String,
  val stubClassName: String,
  val launchMode: Int,
  val launchToken: String,
  val timestampMillis: Long = System.currentTimeMillis(),
)

/**
 * Tracks logical per-instance virtual task stacks so back navigation, singleTop/singleTask,
 * and multi-instance diagnostics remain cleanly separated per instanceId.
 */
class TaskStackManager {
  private val stacks = ConcurrentHashMap<String, MutableList<TaskStackEntry>>()

  fun push(entry: TaskStackEntry) {
    val list = stacks.getOrPut(entry.instanceId) { mutableListOf() }
    synchronized(list) {
      when (entry.launchMode) {
        StubSlotSelector.LAUNCH_MODE_SINGLE_TOP -> {
          val top = list.lastOrNull()
          if (top?.activityClassName == entry.activityClassName) {
            list[list.lastIndex] = entry
            return
          }
        }
        StubSlotSelector.LAUNCH_MODE_SINGLE_TASK,
        StubSlotSelector.LAUNCH_MODE_SINGLE_INSTANCE -> {
          val existingIdx = list.indexOfLast { it.activityClassName == entry.activityClassName }
          if (existingIdx >= 0) {
            while (list.size > existingIdx) {
              list.removeAt(list.lastIndex)
            }
          }
        }
      }
      list.add(entry)
    }
  }

  fun popByToken(instanceId: String, launchToken: String) {
    val list = stacks[instanceId] ?: return
    synchronized(list) {
      val idx = list.indexOfLast { it.launchToken == launchToken }
      if (idx >= 0) {
        list.removeAt(idx)
      }
    }
  }

  fun clearInstance(instanceId: String) {
    stacks.remove(instanceId)
  }

  fun snapshot(instanceId: String): List<TaskStackEntry> {
    val list = stacks[instanceId] ?: return emptyList()
    return synchronized(list) { list.toList() }
  }
}
