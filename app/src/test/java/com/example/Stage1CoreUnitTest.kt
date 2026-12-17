package com.example

import com.example.registry.AxmlManifestParser
import com.example.storage.VirtualSharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class Stage1CoreUnitTest {

  @get:Rule val tempFolder = TemporaryFolder()

  @Test
  fun resolveClassName_handlesRelativeAndShortNames() {
    assertEquals(
      "com.jvirtu.fixture.poc.FixtureMainActivity",
      AxmlManifestParser.resolveClassName("com.jvirtu.fixture.poc", ".FixtureMainActivity"),
    )
    assertEquals(
      "com.jvirtu.fixture.poc.FixtureApplication",
      AxmlManifestParser.resolveClassName("com.jvirtu.fixture.poc", "FixtureApplication"),
    )
    assertEquals(
      "org.other.App",
      AxmlManifestParser.resolveClassName("com.jvirtu.fixture.poc", "org.other.App"),
    )
    assertNull(AxmlManifestParser.resolveClassName("com.jvirtu.fixture.poc", ""))
  }

  @Test
  fun virtualSharedPreferences_isolatesTwoInstances() {
    val fileA = File(tempFolder.newFolder("inst_a"), "fixture_prefs.xml")
    val fileB = File(tempFolder.newFolder("inst_b"), "fixture_prefs.xml")

    val prefsA = VirtualSharedPreferences(fileA)
    val prefsB = VirtualSharedPreferences(fileB)

    prefsA.edit().putInt("counter", 7).putString("note", "alpha").commit()
    prefsB.edit().putInt("counter", 42).putString("note", "beta").commit()

    assertNotEquals(fileA.absolutePath, fileB.absolutePath)

    // Reload fresh instances from disk to prove persistence
    val reloadedA = VirtualSharedPreferences(fileA)
    val reloadedB = VirtualSharedPreferences(fileB)

    assertEquals(7, reloadedA.getInt("counter", 0))
    assertEquals("alpha", reloadedA.getString("note", null))
    assertEquals(42, reloadedB.getInt("counter", 0))
    assertEquals("beta", reloadedB.getString("note", null))
  }

  @Test
  fun virtualSharedPreferences_supportsRemoveAndClear() {
    val file = File(tempFolder.newFolder("inst_c"), "prefs.xml")
    val prefs = VirtualSharedPreferences(file)
    prefs.edit().putInt("k1", 1).putBoolean("k2", true).commit()
    assertTrue(prefs.contains("k1"))

    prefs.edit().remove("k1").commit()
    assertFalse(prefs.contains("k1"))
    assertTrue(prefs.getBoolean("k2", false))

    prefs.edit().clear().commit()
    assertTrue(prefs.all.isEmpty())
  }
}
