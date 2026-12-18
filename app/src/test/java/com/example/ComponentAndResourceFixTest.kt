package com.example

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import com.example.compat.PermissionBroker
import com.example.compat.VirtualGmsEngine
import com.example.compat.VirtualPackageManagerFacade
import com.example.registry.AxmlManifestParser
import com.example.registry.VirtualPackageRecord
import com.example.registry.VirtualProviderEntry
import com.example.registry.VirtualRegistryRepository
import com.example.runtime.CompatibilityStatus
import com.example.runtime.GuestClassLoaderFactory
import com.example.runtime.GuestResourceLoader
import com.example.runtime.GuestRuntimeSession
import com.example.runtime.PendingLaunchRecord
import com.example.runtime.PerformanceManager
import com.example.runtime.StubActivityStandard
import com.example.runtime.VirtualActivityAdapter
import com.example.runtime.VirtualGuestContext
import com.example.runtime.VirtualRuntimeManager
import com.example.storage.VirtualStorageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ComponentAndResourceFixTest {

  @get:Rule val tempFolder = TemporaryFolder()

  private lateinit var context: Context
  private lateinit var storage: VirtualStorageManager
  private lateinit var repo: VirtualRegistryRepository
  private lateinit var facade: VirtualPackageManagerFacade

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    val internalRoot = tempFolder.newFolder("internal")
    val externalRoot = tempFolder.newFolder("external")
    storage = VirtualStorageManager(internalRoot, externalRoot)
    repo = VirtualRegistryRepository(storage)
    val perms = PermissionBroker(storage)
    val gms = VirtualGmsEngine(context, storage, repo)
    facade = VirtualPackageManagerFacade(context, repo, perms, gms)
    VirtualRuntimeManager.initialize(
      context = context,
      storage = storage,
      registry = repo,
      permissions = perms,
      pmFacade = facade,
      perfManager = PerformanceManager(storage),
      gms = gms,
    )
  }

  @Test
  fun axmlParser_extractsProviderFileProviderPathsMetaData_andActivityThemes() {
    val xmlResId = 0x7f130001
    val appThemeId = android.R.style.Theme_Material_Light_NoActionBar
    val actThemeId = android.R.style.Theme_Material_NoActionBar
    val axml =
      buildMinimalAxml(
        packageName = "com.chordbot",
        appThemeRef = appThemeId,
        activityName = "com.chordbot.AIRAppEntry",
        activityThemeRef = actThemeId,
        providerName = "androidx.core.content.FileProvider",
        providerAuthority = "com.chordbot.fileprovider",
        metaName = "android.support.FILE_PROVIDER_PATHS",
        metaResourceRef = xmlResId,
      )

    val parsed = AxmlManifestParser.parse(axml)
    assertEquals("com.chordbot", parsed.packageName)
    assertEquals(appThemeId, parsed.applicationThemeResId)
    assertEquals(actThemeId, parsed.activityThemes["com.chordbot.AIRAppEntry"])
    val prov = parsed.declaredProviders.firstOrNull { it.className == "androidx.core.content.FileProvider" }
    assertNotNull(prov)
    assertEquals(listOf("com.chordbot.fileprovider"), prov!!.authorities)
    assertTrue(prov.grantUriPermissions)
    assertEquals(xmlResId, prov.metaDataXmlResources["android.support.FILE_PROVIDER_PATHS"])
  }

  @Test
  fun virtualGuestPackageManager_servesProviderMetaData_andGetXmlFromGuestResources() {
    val fakeXmlResId = R.xml.backup_rules
    val guestRes = Resources(context.assets, context.resources.displayMetrics, context.resources.configuration)
    val pkgRecord =
      VirtualPackageRecord(
        virtualPackageId = "com_chordbot_test",
        packageName = "com.chordbot",
        label = "Chordbot",
        versionCode = 1L,
        versionName = "1.0",
        minSdk = 21,
        targetSdk = 33,
        applicationClassName = null,
        launchActivityClassName = "com.chordbot.AIRAppEntry",
        declaredActivities = listOf("com.chordbot.AIRAppEntry"),
        applicationThemeResId = android.R.style.Theme_Material_Light_NoActionBar,
        declaredProviders =
          listOf(
            VirtualProviderEntry(
              className = "androidx.core.content.FileProvider",
              authorities = listOf("com.chordbot.fileprovider"),
              exported = false,
              grantUriPermissions = true,
              metaDataXmlResources = mapOf("android.support.FILE_PROVIDER_PATHS" to fakeXmlResId),
            )
          ),
        signerDigests = emptyList(),
        supportedAbisInApk = listOf("arm64-v8a"),
        apkSha256 = "abc",
        apkSizeBytes = 100L,
        baseApkPath = "",
        importedAtMillis = 0L,
      )
    repo.upsertPackage(pkgRecord)
    val inst = repo.createEmptyInstance(pkgRecord.virtualPackageId, "Clone 1")
    val session =
      GuestRuntimeSession(
        sessionId = "sess_xml",
        packageRecord = pkgRecord,
        instanceRecord = inst,
        storagePaths = storage.instancePaths(inst.instanceId),
        guestClassLoader = GuestClassLoaderFactory.resolveBootParent(context),
        guestResources = guestRes,
        guestApplicationInfo = context.applicationInfo,
        resourceStrategy = "TEST",
        selectedNativeAbi = "arm64-v8a",
        extractedNativeCount = 0,
      )
    val guestCtx = VirtualGuestContext(context, session, storage)

    @Suppress("DEPRECATION")
    val providerInfo =
      guestCtx.packageManager.resolveContentProvider("com.chordbot.fileprovider", PackageManager.GET_META_DATA)
    assertNotNull(providerInfo)
    assertTrue(providerInfo!!.grantUriPermissions)
    assertNotNull(providerInfo.metaData)
    assertEquals(fakeXmlResId, providerInfo.metaData!!.getInt("android.support.FILE_PROVIDER_PATHS"))

    val parser = providerInfo.loadXmlMetaData(guestCtx.packageManager, "android.support.FILE_PROVIDER_PATHS")
    assertNotNull("FileProvider FILE_PROVIDER_PATHS XML must load via Guest Resources", parser)
    parser?.close()
  }

  @Test
  fun guestContext_andActivityAdapter_bindThemeToGuestResourcesWithoutBlockedFailure() {
    val guestRes = Resources(context.assets, context.resources.displayMetrics, context.resources.configuration)
    val pkgRecord =
      VirtualPackageRecord(
        virtualPackageId = "com_paidtasks_test",
        packageName = "com.google.android.apps.paidtasks",
        label = "Opinion Rewards",
        versionCode = 100L,
        versionName = "2.0",
        minSdk = 21,
        targetSdk = 33,
        applicationClassName = null,
        launchActivityClassName = "com.google.android.apps.paidtasks.activity.LaunchActivity",
        declaredActivities = listOf("com.google.android.apps.paidtasks.activity.LaunchActivity"),
        applicationThemeResId = android.R.style.Theme_Material_Light_NoActionBar,
        activityThemes =
          mapOf(
            "com.google.android.apps.paidtasks.activity.LaunchActivity" to
              android.R.style.Theme_Material_Light_NoActionBar
          ),
        signerDigests = emptyList(),
        supportedAbisInApk = listOf("arm64-v8a"),
        apkSha256 = "def",
        apkSizeBytes = 100L,
        baseApkPath = "",
        importedAtMillis = 0L,
      )
    repo.upsertPackage(pkgRecord)
    val inst = repo.createEmptyInstance(pkgRecord.virtualPackageId, "Clone 1")
    val session =
      GuestRuntimeSession(
        sessionId = "sess_theme",
        packageRecord = pkgRecord,
        instanceRecord = inst,
        storagePaths = storage.instancePaths(inst.instanceId),
        guestClassLoader = GuestClassLoaderFactory.resolveBootParent(context),
        guestResources = guestRes,
        guestApplicationInfo = context.applicationInfo,
        resourceStrategy = "TEST",
        selectedNativeAbi = "arm64-v8a",
        extractedNativeCount = 0,
      )

    // 1. VirtualGuestContext.theme binds directly to session.guestResources
    val guestCtx = VirtualGuestContext(context, session, storage)
    assertSame(guestRes, guestCtx.theme.resources)

    // 2. VirtualActivityAdapter binds Activity.mResources and Theme.guestBinding cleanly
    val controller = Robolectric.buildActivity(TestEmptyActivity::class.java)
    val activity = controller.get()
    val launchRecord =
      PendingLaunchRecord(
        launchToken = "tok",
        session = session,
        targetActivityClassName = "com.google.android.apps.paidtasks.activity.LaunchActivity",
        stubClassName = StubActivityStandard::class.java.name,
        launchMode = 0,
        guestIntent = null,
      )
    VirtualActivityAdapter.preAttachResources(activity, launchRecord)
    controller.create()
    val probes = VirtualActivityAdapter.attachVirtualEnvironment(activity, launchRecord, storage)

    val themeProbe = probes.firstOrNull { it.component == "Theme.guestBinding" }
    assertNotNull(themeProbe)
    assertEquals(CompatibilityStatus.WORKING, themeProbe!!.status)
    assertSame(guestRes, activity.resources)
    assertSame(guestRes, activity.theme.resources)
  }

  @Test
  fun guestResourceLoader_populatesSplitNames_matchingExistingSplits() {
    val signer = TestApkFixtureBuilder.generateSigner("SplitMetaTest", 2201L)
    val unsigned =
      TestApkFixtureBuilder.buildUnsignedApk(
        destFile = tempFolder.newFile("split_u.apk"),
        packageName = "com.example.splitapp",
        versionCode = 1L,
      )
    val signedBase = TestApkFixtureBuilder.signApk(unsigned, tempFolder.newFile("base.apk"), signer)
    val splitCopy = File(tempFolder.root, "split_config.xxhdpi.apk").apply { writeBytes(signedBase.readBytes()) }

    val pkg =
      VirtualPackageRecord(
        virtualPackageId = "splitapp_1",
        packageName = "com.example.splitapp",
        label = "SplitApp",
        versionCode = 1L,
        versionName = "1.0",
        minSdk = 21,
        targetSdk = 33,
        applicationClassName = null,
        launchActivityClassName = "com.example.splitapp.MainActivity",
        declaredActivities = listOf("com.example.splitapp.MainActivity"),
        signerDigests = listOf(signer.sha256),
        supportedAbisInApk = listOf("arm64-v8a"),
        apkSha256 = "123",
        apkSizeBytes = signedBase.length(),
        baseApkPath = signedBase.absolutePath,
        splitNames = listOf("config.xxhdpi"),
        splitApkPaths = listOf(splitCopy.absolutePath),
        importedAtMillis = 0L,
      )

    val loaded = GuestResourceLoader.load(context, pkg, tempFolder.newFolder("data").absolutePath, "s_split")
    assertEquals(listOf("config.xxhdpi"), loaded.applicationInfo.splitNames?.toList())
    assertEquals(listOf(splitCopy.absolutePath), loaded.applicationInfo.splitPublicSourceDirs?.toList())
  }

  class TestEmptyActivity : Activity()

  private fun buildMinimalAxml(
    packageName: String,
    appThemeRef: Int,
    activityName: String,
    activityThemeRef: Int,
    providerName: String,
    providerAuthority: String,
    metaName: String,
    metaResourceRef: Int,
  ): ByteArray {
    val poolStrings =
      listOf(
        "manifest",
        "package",
        "application",
        "theme",
        "activity",
        "name",
        "provider",
        "authorities",
        "grantUriPermissions",
        "meta-data",
        "resource",
        packageName,
        activityName,
        providerName,
        providerAuthority,
        metaName,
      )
    fun idx(s: String): Int = poolStrings.indexOf(s)

    val spChunk = buildStringPoolChunk(poolStrings)
    val body = ByteArrayOutputStream()

    // <manifest package="...">
    body.write(
      startElement(
        nameIdx = idx("manifest"),
        attrs = listOf(Attr(idx("package"), idx(packageName), 0x03, idx(packageName))),
      )
    )
    // <application android:theme="@ref">
    body.write(
      startElement(
        nameIdx = idx("application"),
        attrs = listOf(Attr(idx("theme"), -1, 0x01, appThemeRef)),
      )
    )
    // <activity android:name="..." android:theme="@ref"/>
    body.write(
      startElement(
        nameIdx = idx("activity"),
        attrs =
          listOf(
            Attr(idx("name"), idx(activityName), 0x03, idx(activityName)),
            Attr(idx("theme"), -1, 0x01, activityThemeRef),
          ),
      )
    )
    body.write(endElement(idx("activity")))

    // <provider android:name="..." android:authorities="..." android:grantUriPermissions="true">
    body.write(
      startElement(
        nameIdx = idx("provider"),
        attrs =
          listOf(
            Attr(idx("name"), idx(providerName), 0x03, idx(providerName)),
            Attr(idx("authorities"), idx(providerAuthority), 0x03, idx(providerAuthority)),
            Attr(idx("grantUriPermissions"), -1, 0x12, -1),
          ),
      )
    )
    //   <meta-data android:name="..." android:resource="@ref"/>
    body.write(
      startElement(
        nameIdx = idx("meta-data"),
        attrs =
          listOf(
            Attr(idx("name"), idx(metaName), 0x03, idx(metaName)),
            Attr(idx("resource"), -1, 0x01, metaResourceRef),
          ),
      )
    )
    body.write(endElement(idx("meta-data")))
    body.write(endElement(idx("provider")))
    body.write(endElement(idx("application")))
    body.write(endElement(idx("manifest")))

    val bodyBytes = body.toByteArray()
    val totalSize = 8 + spChunk.size + bodyBytes.size
    val out = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
    out.putShort(0x0003) // AXML file header
    out.putShort(8)
    out.putInt(totalSize)
    out.put(spChunk)
    out.put(bodyBytes)
    return out.array()
  }

  private data class Attr(val nameIdx: Int, val rawValueIdx: Int, val dataType: Int, val data: Int)

  private fun buildStringPoolChunk(strings: List<String>): ByteArray {
    val entries = ByteArrayOutputStream()
    val offsets = IntArray(strings.size)
    strings.forEachIndexed { i, s ->
      offsets[i] = entries.size()
      val utf8 = s.toByteArray(Charsets.UTF_8)
      entries.write(utf8.size and 0x7F) // char count
      entries.write(utf8.size and 0x7F) // byte count
      entries.write(utf8)
      entries.write(0)
    }
    while (entries.size() % 4 != 0) entries.write(0)
    val stringData = entries.toByteArray()
    val headerSize = 28
    val stringsStart = headerSize + strings.size * 4
    val chunkSize = stringsStart + stringData.size
    val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(0x0001)
    buf.putShort(headerSize.toShort())
    buf.putInt(chunkSize)
    buf.putInt(strings.size)
    buf.putInt(0) // styleCount
    buf.putInt(1 shl 8) // UTF-8 flag
    buf.putInt(stringsStart)
    buf.putInt(0) // stylesStart
    offsets.forEach { buf.putInt(it) }
    buf.put(stringData)
    return buf.array()
  }

  private fun startElement(nameIdx: Int, attrs: List<Attr>): ByteArray {
    val attrSize = 20
    val headerSize = 16
    val extHeaderSize = 20 // 36 - 16
    val chunkSize = 36 + attrs.size * attrSize
    val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(0x0102)
    buf.putShort(headerSize.toShort())
    buf.putInt(chunkSize)
    buf.putInt(1) // lineNumber
    buf.putInt(-1) // comment
    buf.putInt(-1) // nsIdx
    buf.putInt(nameIdx)
    buf.putShort(extHeaderSize.toShort()) // attrStart relative to chunkStart + 16
    buf.putShort(attrSize.toShort())
    buf.putShort(attrs.size.toShort())
    buf.putShort(0) // idIndex
    buf.putShort(0) // classIndex
    buf.putShort(0) // styleIndex
    attrs.forEach { a ->
      buf.putInt(-1) // ns
      buf.putInt(a.nameIdx)
      buf.putInt(a.rawValueIdx)
      buf.putShort(8) // typedValueSize
      buf.put(0) // res0
      buf.put(a.dataType.toByte())
      buf.putInt(a.data)
    }
    return buf.array()
  }

  private fun endElement(nameIdx: Int): ByteArray {
    val buf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(0x0103)
    buf.putShort(16)
    buf.putInt(24)
    buf.putInt(1)
    buf.putInt(-1)
    buf.putInt(-1)
    buf.putInt(nameIdx)
    return buf.array()
  }
}
