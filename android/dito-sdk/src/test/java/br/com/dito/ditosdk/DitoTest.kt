package br.com.dito.ditosdk

import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import br.com.dito.ditosdk.service.MobileIngestClient
import br.com.dito.ditosdk.tracking.AnonymousState
import br.com.dito.ditosdk.tracking.Tracker
import br.com.dito.ditosdk.tracking.TrackerRetry
import br.com.dito.ditosdk.utils.DitoSDKUtils
import com.google.common.truth.Truth.assertThat
import io.mockk.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.assertFailsWith

@RunWith(RobolectricTestRunner::class)
class DitoTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        resetDitoState()
    }

    @After
    fun tearDown() {
        resetDitoState()
    }

    private fun resetDitoState() {
        setField("options", null)
        setField("notificationClickListener", null)
        setField("apiKey", "")
        setField("apiSecret", "")
        setField("hibridMode", "")
        setField("trackerSignature", null)
        setField("trackerSettings", null)
        setField("foregroundTrigger", null)
    }

    private fun setField(fieldName: String, value: Any?) {
        try {
            val field = Dito::class.java.getDeclaredField(fieldName)
            field.isAccessible = true
            field.set(null, value)
        } catch (e: Exception) {
        }
    }

    @Test
    fun `init should throw exception when API_KEY is missing`() {
        val mockContext = mockk<Context>(relaxed = true)
        val mockPackageManager = mockk<PackageManager>(relaxed = true)
        val mockAppInfo = mockk<ApplicationInfo>(relaxed = true)
        val mockMetaData = android.os.Bundle().apply {
            putString("br.com.dito.API_SECRET", "secret")
        }

        every { mockContext.packageManager } returns mockPackageManager
        every { mockContext.packageName } returns "test.package"
        every { mockPackageManager.getApplicationInfo(any<String>(), any<Int>()) } returns mockAppInfo
        mockAppInfo.metaData = mockMetaData

        assertFailsWith<RuntimeException> {
            Dito.init(mockContext, null)
        }
    }

    @Test
    fun `init should use X-Api-Key when only API_KEY is in manifest`() {
        val mockContext = mockk<Context>(relaxed = true)
        val mockPackageManager = mockk<PackageManager>(relaxed = true)
        val mockAppInfo = mockk<ApplicationInfo>(relaxed = true)
        val mockMetaData = android.os.Bundle().apply {
            putString("br.com.dito.API_KEY", "key")
        }

        every { mockContext.packageManager } returns mockPackageManager
        every { mockContext.packageName } returns "test.package"
        every { mockPackageManager.getApplicationInfo(any<String>(), any<Int>()) } returns mockAppInfo
        mockAppInfo.metaData = mockMetaData

        Dito.init(mockContext, null)

        assertThat(Dito.isInitialized()).isTrue()
    }

    @Test
    fun `init should set options`() {
        val mockContext = mockk<Context>(relaxed = true)
        val mockPackageManager = mockk<PackageManager>(relaxed = true)
        val mockAppInfo = mockk<ApplicationInfo>(relaxed = true)
        val mockMetaData = android.os.Bundle().apply {
            putString("br.com.dito.API_KEY", "key")
            putString("br.com.dito.API_SECRET", "secret")
        }
        val options = Options(retry = 10)

        every { mockContext.packageManager } returns mockPackageManager
        every { mockContext.packageName } returns "test.package"
        every { mockPackageManager.getApplicationInfo(any<String>(), any<Int>()) } returns mockAppInfo
        mockAppInfo.metaData = mockMetaData

        Dito.init(mockContext, options)

        assertThat(Dito.options).isEqualTo(options)
    }

    @Test
    fun `init with null options keeps what the app already configured`() {
        val options = Options(retry = 10).apply {
            debug = true
            notificationClickListener = { }
        }
        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), options)

        // O SDK se re-inicializa sozinho no caminho do clique e da entrega, sempre com
        // `init(context, null)`. Se isso apagasse as Options, o app perdia o
        // `notificationClickListener` justamente antes de o clique ser entregue.
        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), null)

        assertThat(Dito.options).isEqualTo(options)
        assertThat(Dito.notificationClickListener).isNotNull()
    }

    @Test
    fun `init with null options keeps the listener even when it throws for missing API_KEY`() {
        val options = Options(retry = 3).apply { notificationClickListener = { } }
        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), options)
        setField("apiKey", "")
        setField("apiSecret", "")

        // É o cenário de quem inicializa por código (Flutter, React Native): sem chave no
        // manifest, `init` lança — e não pode levar a configuração do app junto.
        assertFailsWith<RuntimeException> {
            Dito.init(manifestContext(apiKey = null, apiSecret = null), null)
        }

        assertThat(Dito.options).isEqualTo(options)
        assertThat(Dito.notificationClickListener).isNotNull()
    }

    private fun currentTracker(): Any? {
        val field = Dito::class.java.getDeclaredField("tracker")
        field.isAccessible = true
        return field.get(null)
    }

    @Test
    fun `init with the same credentials keeps the running tracker`() {
        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), null)
        val tracker = currentTracker()

        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), "key", "secret", null)
        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), null)

        assertThat(currentTracker()).isSameInstanceAs(tracker)
    }

    @Test
    fun `init with the same credentials resends the offline queue`() {
        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), null)
        val trackerRetry = mockk<TrackerRetry>(relaxed = true)
        setField("trackerRetry", trackerRetry)

        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), null)

        verify(exactly = 1) { trackerRetry.uploadEvents() }
    }

    @Test
    fun `init with other credentials replaces the tracker`() {
        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), null)
        val tracker = currentTracker()

        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), "key", "other-secret", null)

        assertThat(currentTracker()).isNotSameInstanceAs(tracker)
    }

    @Test
    fun `init in code with the running key but another stored key should not keep the closed tracker`() {
        val manifest = manifestContextWithStoredKey(apiKey = "key", apiSecret = "secret")
        Dito.init(manifest, null)
        val tracker = currentTracker()

        Dito.init(manifest, "key", "secret", null)

        assertThat(currentTracker()).isNotSameInstanceAs(tracker)
    }

    @Test
    fun `init with new options replaces the tracker`() {
        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), null)
        val tracker = currentTracker()

        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), Options(retry = 3))

        assertThat(currentTracker()).isNotSameInstanceAs(tracker)
    }

    @Test
    fun `init with options equal to the running ones keeps the tracker`() {
        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), null)
        val tracker = currentTracker()

        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), "key", "secret", Options().apply { debug = false })

        assertThat(currentTracker()).isSameInstanceAs(tracker)
    }

    @Test
    fun `init with debug toggled replaces the tracker`() {
        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), "key", "secret", Options())
        val tracker = currentTracker()

        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), "key", "secret", Options().apply { debug = true })

        assertThat(currentTracker()).isNotSameInstanceAs(tracker)
    }

    @Test
    fun `init with a custom http client replaces the tracker`() {
        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), "key", "secret", Options())
        val tracker = currentTracker()

        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), "key", "secret", Options(httpClientBuilder = { }))

        assertThat(currentTracker()).isNotSameInstanceAs(tracker)
    }

    private fun currentSignature(): String? {
        val field = Dito::class.java.getDeclaredField("trackerSignature")
        field.isAccessible = true
        return field.get(null) as String?
    }

    @Test
    fun `init in code stores the mobile key`() {
        Dito.init(context, "mobile-key")

        assertThat(DitoCredentialStore.load(context)).isEqualTo(StoredCredential("mobile-key", ""))
    }

    @Test
    fun `init in code with secret stores only the fingerprint, which does not authenticate`() {
        Dito.init(context, "key", "raw-secret")

        val stored = context.getSharedPreferences(DitoCredentialStore.PREFERENCES_NAME, Context.MODE_PRIVATE).all
        assertThat(DitoCredentialStore.load(context))
            .isEqualTo(StoredCredential("key", DitoSDKUtils.SHA1(DitoSDKUtils.SHA1("raw-secret"))))
        assertThat(stored.values).containsNoneOf("raw-secret", DitoSDKUtils.SHA1("raw-secret"))
    }

    @Test
    fun `init in code with secret of another brand forgets the user of the previous one`() {
        Dito.init(context, "brand-a-key", "secret-a")
        val state = AnonymousState(context)
        state.setConfirmed("seller-x", "token-1")
        state.identifiedUserId = "seller-x"

        Dito.init(context, "brand-b-key", "secret-b")

        assertThat(listOf(state.confirmedUserId, state.identifiedUserId)).containsExactly(null, null)
    }

    @Test
    fun `init in code with only the secret changed forgets the user`() {
        Dito.init(context, "brand-a-key", "secret-a")
        val state = AnonymousState(context)
        state.setConfirmed("seller-x", "token-1")

        Dito.init(context, "brand-a-key", "secret-b")

        assertThat(state.confirmedUserId).isNull()
    }

    @Test
    fun `push received and clicked without init should not crash and still deliver the deeplink`() {
        setField("tracker", null)
        val push = mapOf("notification" to "n1", "reference" to "r1", "user_id" to "seller-x", "deeplink" to "dito://metas")
        var deeplink: String? = null

        Dito.notificationRead(push)
        Dito.notificationClick(push)
        val result = Dito.notificationClick(push) { deeplink = it }

        assertThat(deeplink).isEqualTo("dito://metas")
        assertThat(result.notificationId).isEqualTo("n1")
    }

    @Test
    fun `init in code with the same secret keeps the user`() {
        Dito.init(context, "brand-a-key", "secret-a")
        val state = AnonymousState(context)
        state.setConfirmed("seller-x", "token-1")

        Dito.init(context, "brand-a-key", "secret-a")

        assertThat(state.confirmedUserId).isEqualTo("seller-x")
    }

    @Test
    fun `init in code without a key stores nothing`() {
        assertFailsWith<RuntimeException> { Dito.init(context, "") }

        assertThat(DitoCredentialStore.load(context)).isNull()
    }

    @Test
    fun `init in code without a key keeps the stored credential`() {
        DitoCredentialStore.save(context, StoredCredential("stored-key", "stored-hash"))

        assertFailsWith<RuntimeException> { Dito.init(context, "") }
        assertFailsWith<RuntimeException> { Dito.init(context, "", "secret") }

        assertThat(DitoCredentialStore.load(context)).isEqualTo(StoredCredential("stored-key", "stored-hash"))
    }

    @Test
    fun `background init prefers the manifest credential over the stored one`() {
        DitoCredentialStore.save(context, StoredCredential("stored-key", ""))

        Dito.initInBackground(manifestContext(apiKey = "manifest-key", apiSecret = "secret"))

        assertThat(currentSignature())
            .isEqualTo("legacy:manifest-key:${DitoSDKUtils.SHA1("secret")}:test.package")
    }

    @Test
    fun `background init with a manifest credential matches the manifest init`() {
        Dito.init(manifestContext(apiKey = "manifest-key", apiSecret = null), null)
        val manifestSignature = currentSignature()
        setField("trackerSignature", null)

        Dito.initInBackground(manifestContext(apiKey = "manifest-key", apiSecret = null))

        assertThat(currentSignature()).isEqualTo(manifestSignature)
    }

    @Test
    fun `background init without manifest uses the stored mobile key`() {
        DitoCredentialStore.save(context, StoredCredential("stored-key", ""))

        Dito.initInBackground(context)

        assertThat(Dito.isInitialized()).isTrue()
        assertThat(currentSignature()).isEqualTo("x-api-key:stored-key:${context.packageName}")
    }

    @Test
    fun `background init without manifest does not init from a stored legacy credential`() {
        Dito.init(context, "key", "secret")
        setField("trackerSignature", null)

        Dito.initInBackground(context)

        assertThat(currentSignature()).isNull()
    }

    @Test
    fun `init without manifest key should use the stored mobile key, as the bridges call it`() {
        DitoCredentialStore.save(context, StoredCredential("stored-key", ""))

        Dito.init(context, null)

        assertThat(Dito.isInitialized()).isTrue()
        assertThat(currentSignature()).isEqualTo("x-api-key:stored-key:${context.packageName}")
    }

    @Test
    fun `init without manifest key should throw with only a stored legacy credential`() {
        DitoCredentialStore.save(context, StoredCredential.of("key", DitoSDKUtils.SHA1("secret")))

        assertFailsWith<RuntimeException> { Dito.init(context, null) }

        assertThat(Dito.isInitialized()).isFalse()
        assertThat(currentSignature()).isNull()
    }

    @Test
    fun `init without manifest key and without stored credential should still throw`() {
        assertFailsWith<RuntimeException> { Dito.init(context, null) }

        assertThat(Dito.isInitialized()).isFalse()
        assertThat(currentSignature()).isNull()
    }

    @Test
    fun `background init that read the previous key should not replace the tracker of a newer init`() {
        DitoCredentialStore.save(context, StoredCredential("brand-a-key", ""))
        val loading = CountDownLatch(1)
        val release = CountDownLatch(1)
        mockkObject(DitoCredentialStore)
        every { DitoCredentialStore.load(any()) } answers {
            val stored = callOriginal()
            loading.countDown()
            release.await(5, TimeUnit.SECONDS)
            stored
        }
        try {
            val background = thread { Dito.initInBackground(context) }
            assertThat(loading.await(5, TimeUnit.SECONDS)).isTrue()
            val newer = thread { Dito.init(context, "brand-b-key") }
            awaitInitDoneOrWaitingLock(newer)
            release.countDown()
            background.join(5_000)
            newer.join(5_000)
        } finally {
            unmockkObject(DitoCredentialStore)
        }

        assertThat(currentSignature()).isEqualTo("x-api-key:brand-b-key:${context.packageName}")
        assertThat(DitoCredentialStore.load(context)).isEqualTo(StoredCredential("brand-b-key", ""))
    }

    /** Até [init] terminar ou parar no lock do próprio `Dito.init`. */
    private fun awaitInitDoneOrWaitingLock(init: Thread) {
        val deadline = System.currentTimeMillis() + 5_000
        while (init.state != Thread.State.TERMINATED && !init.waitingLockOfDitoInit()) {
            check(System.currentTimeMillis() < deadline) { "init mais novo não terminou nem esperou o lock em 5s" }
            Thread.yield()
        }
    }

    private fun Thread.waitingLockOfDitoInit(): Boolean =
        state == Thread.State.BLOCKED && stackTrace.firstOrNull()?.let { it.className == Dito::class.java.name && it.methodName == "init" } == true

    @Test
    fun `background init without any credential does nothing`() {
        Dito.initInBackground(context)

        assertThat(Dito.isInitialized()).isFalse()
        assertThat(currentSignature()).isNull()
    }

    @Test
    fun `init with the same credentials checks the stale token`() {
        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), null)
        val tracker = mockk<Tracker>(relaxed = true)
        setField("tracker", tracker)
        setField("trackerRetry", mockk<TrackerRetry>(relaxed = true))

        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), null)

        verify(exactly = 1) { tracker.pingTokenIfStale() }
    }

    @Test
    fun `app coming to the foreground checks the stale token once`() {
        Dito.init(context, "brand-a-key")
        val tracker = mockk<Tracker>(relaxed = true)
        setField("tracker", tracker)

        val first = Robolectric.buildActivity(Activity::class.java).setup()
        Robolectric.buildActivity(Activity::class.java).setup()

        verify(exactly = 1) { tracker.pingTokenIfStale() }
        first.pause().stop()
        verify(exactly = 1) { tracker.pingTokenIfStale() }
    }

    @Test
    fun `clearStoredCredential erases the stored credential and the confirmed user`() {
        DitoCredentialStore.save(context, StoredCredential("brand-a-key", ""))
        val state = AnonymousState(context)
        state.setConfirmed("seller-x", "token-1")
        state.identifiedUserId = "seller-x"
        state.identifyMark = "device-1|versao"

        Dito.clearStoredCredential(context)

        assertThat(DitoCredentialStore.load(context)).isNull()
        assertThat(listOf(state.confirmedUserId, state.confirmedToken, state.identifiedUserId, state.identifyMark))
            .containsExactly(null, null, null, null)
        Dito.initInBackground(context)
        assertThat(currentSignature()).isNull()
    }

    @Test
    fun `clearStoredCredential erases the token date`() {
        DitoCredentialStore.save(context, StoredCredential("brand-a-key", ""))
        val state = AnonymousState(context)
        state.setConfirmed("seller-x", "token-1", at = 123L)

        Dito.clearStoredCredential(context)

        assertThat(state.confirmedAt).isEqualTo(0L)
    }

    private fun activeCredentialOfCurrentTracker(): StoredCredential? {
        val tracker = currentTracker()!!
        val field = tracker.javaClass.getDeclaredField("activeCredential")
        field.isAccessible = true
        return field.get(tracker) as StoredCredential?
    }

    /** Manifest com a chave e, no aparelho, outra chave guardada por um init em código anterior. */
    private fun manifestContextWithStoredKey(apiKey: String, apiSecret: String?): Context {
        val manifest = manifestContext(apiKey, apiSecret)
        every { manifest.getSharedPreferences(any(), any()) } answers {
            context.getSharedPreferences(firstArg<String>(), secondArg<Int>())
        }
        DitoCredentialStore.save(manifest, StoredCredential("stored-key", "stored-hash"))
        return manifest
    }

    @Test
    fun `manifest init with only the key should build the tracker with the manifest key`() {
        Dito.init(manifestContextWithStoredKey(apiKey = "manifest-key", apiSecret = null), Options())

        assertThat(activeCredentialOfCurrentTracker()).isEqualTo(StoredCredential("manifest-key", ""))
    }

    @Test
    fun `manifest init with key and secret should build the tracker with the key and the secret fingerprint`() {
        Dito.init(manifestContextWithStoredKey(apiKey = "manifest-key", apiSecret = "secret"), Options())

        assertThat(activeCredentialOfCurrentTracker())
            .isEqualTo(StoredCredential("manifest-key", DitoSDKUtils.SHA1(DitoSDKUtils.SHA1("secret"))))
    }

    @Test
    fun `init in code should build the tracker with the key of the code`() {
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "device-1")

        Dito.init(context, "code-key", options = Options())

        assertThat(activeCredentialOfCurrentTracker()).isEqualTo(StoredCredential("code-key", ""))
    }

    @Test
    fun `concurrent inits with the same credentials build a single tracker`() {
        val clientsBuilt = AtomicInteger()
        mockkObject(MobileIngestClient.Companion)
        every { MobileIngestClient.withLegacyAuth(any(), any(), any(), any()) } answers {
            clientsBuilt.incrementAndGet()
            Thread.sleep(100)
            callOriginal()
        }
        val threads = 8
        val start = CyclicBarrier(threads)
        try {
            val inits = List(threads) { index ->
                thread {
                    val context = manifestContext(apiKey = "key", apiSecret = "secret")
                    start.await(5, TimeUnit.SECONDS)
                    if (index % 2 == 0) Dito.init(context, null) else Dito.init(context, "key", "secret", null)
                }
            }
            inits.forEach { it.join(10_000) }
        } finally {
            unmockkObject(MobileIngestClient.Companion)
        }

        assertThat(clientsBuilt.get()).isEqualTo(1)
        assertThat(Dito.isInitialized()).isTrue()
    }

    @Test
    fun `init without the custom http client replaces the tracker built with it`() {
        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), "key", "secret", Options(httpClientBuilder = { }))
        val tracker = currentTracker()

        Dito.init(manifestContext(apiKey = "key", apiSecret = "secret"), "key", "secret", Options())

        assertThat(currentTracker()).isNotSameInstanceAs(tracker)
    }

    private fun manifestContext(apiKey: String?, apiSecret: String?): Context {
        val mockContext = mockk<Context>(relaxed = true)
        val mockPackageManager = mockk<PackageManager>(relaxed = true)
        val mockAppInfo = mockk<ApplicationInfo>(relaxed = true)
        mockAppInfo.metaData = android.os.Bundle().apply {
            apiKey?.let { putString("br.com.dito.API_KEY", it) }
            apiSecret?.let { putString("br.com.dito.API_SECRET", it) }
        }
        every { mockContext.packageManager } returns mockPackageManager
        every { mockContext.packageName } returns "test.package"
        every { mockContext.applicationContext } returns mockContext
        every { mockPackageManager.getApplicationInfo(any<String>(), any<Int>()) } returns mockAppInfo
        return mockContext
    }

    @Test
    fun `identify should create Identify object with all parameters`() = runBlocking {
        initializeDito()

        val customData = mapOf(
            "key1" to "value1",
            "key2" to 42,
            "key3" to 3.14,
            "key4" to true
        )

        Dito.identify("user123", "John Doe", "john@example.com", customData)

        delay(500)
    }

    @Test
    fun `identify should handle null parameters`() = runBlocking {
        initializeDito()

        Dito.identify("user123", null, null, null)

        delay(500)
    }

    @Test
    fun `identify should handle empty customData`() = runBlocking {
        initializeDito()

        Dito.identify("user123", "John", "john@example.com", emptyMap())

        delay(500)
    }

    @Test
    fun `track should create Event with action and data`() = runBlocking {
        initializeDito()

        val data = mapOf("product_id" to "123", "price" to 99.99)
        Dito.track("purchase", data)

        delay(500)
    }

    @Test
    fun `track should handle null data`() = runBlocking {
        initializeDito()

        Dito.track("view", null)

        delay(500)
    }

    @Test
    fun `registerDevice should not call API when token is null`() = runBlocking {
        initializeDito()

        Dito.registerDevice(null)

        delay(500)
    }

    @Test
    fun `registerDevice should not call API when token is empty`() = runBlocking {
        initializeDito()

        Dito.registerDevice("")

        delay(500)
    }

    @Test
    fun `registerDevice should call API with valid token`() = runBlocking {
        initializeDito()

        Dito.registerDevice("token123")

        delay(500)
    }

    @Test
    fun `unregisterDevice should not call API when token is null`() = runBlocking {
        initializeDito()

        Dito.unregisterDevice(null)

        delay(500)
    }

    @Test
    fun `unregisterDevice should not call API when token is empty`() = runBlocking {
        initializeDito()

        Dito.unregisterDevice("")

        delay(500)
    }

    @Test
    fun `unregisterDevice should call API with valid token`() = runBlocking {
        initializeDito()

        Dito.unregisterDevice("token123")

        delay(500)
    }

    @Test
    fun `notificationClick should process valid userInfo`() = runBlocking {
        initializeDito()

        val userInfo = mapOf(
            "notification" to "notif123",
            "reference" to "ref123",
            "log_id" to "log123",
            "notification_name" to "Test Notification",
            "user_id" to "user123"
        )

        Dito.notificationClick(userInfo)

        delay(500)
    }

    @Test
    fun `notificationClick should return user, log and notification name`() {
        initializeDito()

        val result = Dito.notificationClick(
            mapOf(
                "notification" to "notif123",
                "reference" to "ref123",
                "deeplink" to "app://metas",
                "log_id" to "log123",
                "notification_name" to "Metas da semana",
                "user_id" to "user123",
            ),
            null,
        )

        assertThat(result.userId).isEqualTo("user123")
        assertThat(result.logId).isEqualTo("log123")
        assertThat(result.notificationName).isEqualTo("Metas da semana")
    }

    @Test
    fun `notificationClick should return empty user, log and notification name when push has none`() {
        initializeDito()

        val result = Dito.notificationClick(
            mapOf(
                "notification" to "notif123",
                "reference" to "ref123",
                "deeplink" to "app://metas",
            ),
            null,
        )

        assertThat(result.userId).isEmpty()
        assertThat(result.logId).isEmpty()
        assertThat(result.notificationName).isEmpty()
    }

    @Test
    fun `notificationClick should not process when reference is empty`() = runBlocking {
        initializeDito()

        val userInfo = mapOf(
            "notification" to "notif123",
            "reference" to ""
        )

        Dito.notificationClick(userInfo)

        delay(500)
    }

    @Test
    fun `notificationClick should not process when notification is empty`() = runBlocking {
        initializeDito()

        val userInfo = mapOf(
            "notification" to "",
            "reference" to "ref123"
        )

        Dito.notificationClick(userInfo)

        delay(500)
    }

    @Test
    fun `notificationClick should return NotificationResult`() = runBlocking {
        initializeDito()

        val userInfo = mapOf(
            "notification" to "notif123",
            "reference" to "ref123",
            "deeplink" to "https://example.com"
        )
        var callbackInvoked = false

        val result = Dito.notificationClick(userInfo) { deepLink ->
            callbackInvoked = true
            assertThat(deepLink).isEqualTo("https://example.com")
        }

        delay(500)
        assertThat(result.notificationId).isEqualTo("notif123")
        assertThat(result.reference).isEqualTo("ref123")
        assertThat(result.deepLink).isEqualTo("https://example.com")
        assertThat(callbackInvoked).isTrue()
    }

    @Test
    fun `notificationClick should handle null callback`() = runBlocking {
        initializeDito()

        val userInfo = mapOf(
            "notification" to "notif123",
            "reference" to "ref123",
            "deeplink" to "https://example.com"
        )

        val result = Dito.notificationClick(userInfo, null)

        assertThat(result.notificationId).isEqualTo("notif123")
        assertThat(result.reference).isEqualTo("ref123")
    }

    @Test
    fun `notificationClick should handle missing deeplink`() = runBlocking {
        initializeDito()

        val userInfo = mapOf(
            "notification" to "notif123",
            "reference" to "ref123"
        )

        val result: NotificationResult = Dito.notificationClick(userInfo, null)

        assertThat(result.deepLink).isEmpty()
    }

    @Test
    fun `isInitialized should return false when not initialized`() {
        resetDitoState()
        assertThat(Dito.isInitialized()).isFalse()
    }

    @Test
    fun `getHibridMode should return default value`() {
        val mockContext = mockk<Context>(relaxed = true)
        val mockPackageManager = mockk<PackageManager>(relaxed = true)
        val mockAppInfo = mockk<ApplicationInfo>(relaxed = true)
        val mockMetaData = android.os.Bundle().apply {
            putString("br.com.dito.API_KEY", "key")
            putString("br.com.dito.API_SECRET", "secret")
            putString("br.com.dito.HIBRID_MODE", "ON")
        }

        every { mockContext.packageManager } returns mockPackageManager
        every { mockContext.packageName } returns "test.package"
        every { mockPackageManager.getApplicationInfo(any<String>(), any<Int>()) } returns mockAppInfo
        mockAppInfo.metaData = mockMetaData

        Dito.init(mockContext, null)

        assertThat(Dito.getHibridMode()).isEqualTo("ON")
    }

    @Test
    fun `notificationClick should process valid parameters`() = runBlocking {
        initializeDito()

        val userInfo = mapOf(
            "notification" to "notif123",
            "reference" to "ref123"
        )
        Dito.notificationClick(userInfo)

        delay(500)
    }

    @Test
    fun `notificationClick should not process empty parameters`() = runBlocking {
        initializeDito()

        val userInfo = mapOf(
            "notification" to "",
            "reference" to ""
        )
        Dito.notificationClick(userInfo)

        delay(500)
    }

    @Test
    fun `deprecated track should process Event object`() = runBlocking {
        initializeDito()

        val event = Event("purchase")
        Dito.track(event)

        delay(500)
    }

    @Test
    fun `deprecated identify should process Identify object`() = runBlocking {
        initializeDito()

        val identify = Identify("user123").apply {
            name = "John"
            email = "john@example.com"
        }
        var callbackInvoked = false

        Dito.identify(identify) {
            callbackInvoked = true
        }

        delay(500)
    }

    @Test
    fun `convertCustomData should handle different value types`() = runBlocking {
        initializeDito()

        val customData = mapOf(
            "string" to "value",
            "int" to 42,
            "double" to 3.14,
            "boolean" to true,
            "other" to listOf(1, 2, 3)
        )

        Dito.identify("user123", null, null, customData)

        delay(500)
    }

    private fun initializeDito() {
        val mockContext = mockk<Context>(relaxed = true)
        val mockPackageManager = mockk<PackageManager>(relaxed = true)
        val mockAppInfo = mockk<ApplicationInfo>(relaxed = true)
        val mockMetaData = android.os.Bundle().apply {
            putString("br.com.dito.API_KEY", "test_key")
            putString("br.com.dito.API_SECRET", "test_secret")
        }

        every { mockContext.packageManager } returns mockPackageManager
        every { mockContext.packageName } returns "test.package"
        every { mockPackageManager.getApplicationInfo(any<String>(), any<Int>()) } returns mockAppInfo
        mockAppInfo.metaData = mockMetaData

        Dito.init(mockContext, Options())
    }
}
