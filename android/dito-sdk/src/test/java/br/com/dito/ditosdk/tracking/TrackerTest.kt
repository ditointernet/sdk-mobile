package br.com.dito.ditosdk.tracking

import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import br.com.dito.ditosdk.BuildConfig
import br.com.dito.ditosdk.Dito
import br.com.dito.ditosdk.Event
import br.com.dito.ditosdk.Identify
import br.com.dito.ditosdk.IdentifyOff
import br.com.dito.ditosdk.service.ActivityMapper
import br.com.dito.ditosdk.service.DeviceIdUnavailableException
import br.com.dito.ditosdk.service.MobileIngestClientInterface
import br.com.dito.ditosdk.utils.parseISO
import com.google.common.truth.Truth.assertThat
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.spyk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancel
import mobileingest.v1.Api
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class TrackerTest {

    private val testScope = TestScope()
    private lateinit var context: Context
    private lateinit var tracker: Tracker
    private lateinit var trackerOffline: TrackerOffline
    private lateinit var mockClient: MobileIngestClientInterface
    private var clock = 1_000_000_000_000L

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        setAndroidId("device-1")
        trackerOffline = mockk(relaxed = true)
        every { trackerOffline.getIdentify() } returns null
        mockClient = mockk<MobileIngestClientInterface>(relaxed = true)
        coEvery { mockClient.activity(any()) } returns Api.Response.getDefaultInstance()
        val mapper = ActivityMapper(context)
        tracker = Tracker(trackerOffline, mockClient, mapper, AnonymousState(context), scope = testScope, now = { clock })
    }

    @After
    fun tearDown() {
        testScope.cancel()
    }

    @Test
    fun `identify should call client and save on success`() = testScope.runTest {
        val identify = Identify("user123")

        tracker.identify(identify, null)

        advanceUntilIdle()
        coVerify { mockClient.activity(any()) }
    }

    @Test
    fun `identify should save offline on exception`() = testScope.runTest {
        val identify = Identify("user123")
        coEvery { mockClient.activity(any()) } throws Exception("Network error")

        tracker.identify(identify, null)

        delay(500)
        verify { trackerOffline.identify(any(), false) }
    }

    @Test
    fun `identify should invoke callback on success`() = testScope.runTest {
        val identify = Identify("user123")
        var receivedStatus: Tracker.OperationStatus? = null
        val callback: (Tracker.OperationStatus?, Throwable?) -> Unit = { status, _ ->
            receivedStatus = status
        }

        tracker.identify(identify, callback)

        delay(500)
        assertThat(receivedStatus).isEqualTo(Tracker.OperationStatus.SENT)
    }

    @Test
    fun `event should call client`() = testScope.runTest {
        tracker.id = "user123"
        val event = Event("purchase")

        tracker.event(event)

        advanceUntilIdle()
        coVerify { mockClient.activity(any()) }
    }

    @Test
    fun `event should save offline on API error`() = testScope.runTest {
        tracker.id = "user123"
        AnonymousState(context).identifiedUserId = "user123"
        val event = Event("purchase")
        coEvery { mockClient.activity(any()) } throws Exception("err")

        tracker.event(event)

        delay(500)
        verify { trackerOffline.event(any(), any(), any(), false, "user123") }
    }

    @Test
    fun `registerToken should call client`() = testScope.runTest {
        tracker.id = "user123"

        tracker.registerToken("token123")

        advanceUntilIdle()
        coVerify { mockClient.activity(any()) }
    }

    @Test
    fun `registerToken of a token confirmed for the user up to 7 days ago should send nothing`() = testScope.runTest {
        val requests = confirmedToken("user123")
        val confirmedAt = clock
        clock += TOKEN_PING_INTERVAL_MS
        var status: Tracker.OperationStatus? = null

        tracker.registerToken("token123") { s, _ -> status = s }

        advanceUntilIdle()
        assertThat(requests).isEmpty()
        assertThat(status).isEqualTo(Tracker.OperationStatus.SENT)
        assertThat(AnonymousState(context).confirmedAt).isEqualTo(confirmedAt)
    }

    @Test
    fun `registerToken of a token confirmed for the user more than 7 days ago should go as ping`() = testScope.runTest {
        val requests = confirmedToken("user123")
        clock += TOKEN_PING_INTERVAL_MS + 1

        tracker.registerToken("token123")

        advanceUntilIdle()
        val ping = requests.single()
        assertThat(ping.userId).isEqualTo("user123")
        assertThat(ping.activitiesList.single().hasTokenRegister()).isFalse()
        assertThat(ping.activitiesList.single().tokenPing.token).isEqualTo("token123")
        assertThat(AnonymousState(context).confirmedAt).isEqualTo(clock)
    }

    @Test
    fun `registerToken of a confirmed token with the date in the future should go as ping`() = testScope.runTest {
        val requests = confirmedToken("user123")
        clock -= 1

        tracker.registerToken("token123")

        advanceUntilIdle()
        assertThat(requests.single().activitiesList.single().tokenPing.token).isEqualTo("token123")
        assertThat(AnonymousState(context).confirmedAt).isEqualTo(clock)
    }

    @Test
    fun `registerToken of a new token should still go as register`() = testScope.runTest {
        val requests = anonymousDevice()
        tracker.id = "user123"
        tracker.registerToken("token123")
        advanceUntilIdle()

        tracker.registerToken("token456")

        advanceUntilIdle()
        assertThat(requests.last().activitiesList.single().tokenRegister.token).isEqualTo("token456")
    }

    @Test
    fun `registerToken of the same token for another user should go as register`() = testScope.runTest {
        val requests = anonymousDevice()
        tracker.id = "user123"
        tracker.registerToken("token123")
        advanceUntilIdle()
        tracker.id = "u2"

        tracker.registerToken("token123")

        advanceUntilIdle()
        assertThat(requests.last().userId).isEqualTo("u2")
        assertThat(requests.last().activitiesList.single().hasTokenRegister()).isTrue()
    }

    @Test
    fun `registerToken that failed should go as register again`() = testScope.runTest {
        val requests = anonymousDevice()
        tracker.id = "user123"
        coEvery { mockClient.activity(any()) } throws Exception("Network error")
        tracker.registerToken("token123")
        advanceUntilIdle()
        coEvery { mockClient.activity(capture(requests)) } returns Api.Response.getDefaultInstance()

        tracker.registerToken("token123")

        advanceUntilIdle()
        assertThat(requests.last().activitiesList.single().hasTokenRegister()).isTrue()
    }

    @Test
    fun `unregisterToken should call client`() = testScope.runTest {
        tracker.id = "user123"

        tracker.unregisterToken("token123")

        advanceUntilIdle()
        coVerify { mockClient.activity(any()) }
    }

    @Test
    fun `logout should clear persisted identify`() = testScope.runTest {
        tracker.id = "user123"

        tracker.logout()

        advanceUntilIdle()
        verify { trackerOffline.deleteIdentify() }
        assertThat(tracker.idOrNull).isNull()
    }

    @Test
    fun `event after logout should go out anonymous, not as the previous user`() = testScope.runTest {
        val requests = anonymousDevice()
        tracker.id = "user123"
        tracker.logout()
        advanceUntilIdle()
        clearMocks(mockClient, trackerOffline, answers = false)

        tracker.event(Event("purchase"))

        advanceUntilIdle()
        assertThat(requests.single().userId).isEmpty()
        verify(exactly = 0) { trackerOffline.event(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `track without identify should go out anonymous with the device id`() = testScope.runTest {
        val requests = anonymousDevice()

        tracker.event(Event("purchase"))

        advanceUntilIdle()
        val request = requests.single()
        assertThat(request.userId).isEmpty()
        assertThat(request.device.deviceId).isEqualTo("device-1")
        assertThat(request.activitiesList.single { it.hasTrack() }.track.event).isEqualTo("purchase")
        verify(exactly = 0) { trackerOffline.event(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `registerToken without identify should go out anonymous`() = testScope.runTest {
        val requests = anonymousDevice()
        var error: Throwable? = null

        tracker.registerToken("token123") { _, e -> error = e }

        advanceUntilIdle()
        assertThat(error).isNull()
        val request = requests.single()
        assertThat(request.userId).isEmpty()
        assertThat(request.device.token).isEqualTo("token123")
        assertThat(request.activitiesList.single { it.hasTokenRegister() }.tokenRegister.token).isEqualTo("token123")
    }

    @Test
    fun `unregisterToken without identify should go out anonymous`() = testScope.runTest {
        val requests = anonymousDevice()
        var error: Throwable? = null

        tracker.unregisterToken("token123") { _, e -> error = e }

        advanceUntilIdle()
        assertThat(error).isNull()
        val request = requests.single()
        assertThat(request.userId).isEmpty()
        assertThat(request.activitiesList.single { it.hasTokenUnregister() }.tokenUnregister.token)
            .isEqualTo("token123")
    }

    @Test
    fun `track at startup should wait for the stored identify and go out identified`() {
        setAndroidId("device-1")
        val requests = Collections.synchronizedList(mutableListOf<Api.Request>())
        coEvery { mockClient.activity(capture(requests)) } returns Api.Response.getDefaultInstance()
        // Threads reais: o load fica preso no disco enquanto o track já está rodando.
        val loading = CountDownLatch(1)
        every { trackerOffline.getIdentify() } answers {
            loading.await(5, TimeUnit.SECONDS)
            storedIdentify()
        }
        val coldTracker = Tracker(trackerOffline, mockClient, ActivityMapper(context), AnonymousState(context))
        try {
            coldTracker.event(Event("purchase"))
            Thread.sleep(300)
            assertThat(requests).isEmpty()

            loading.countDown()
            coVerify(timeout = 5000) { mockClient.activity(any()) }
            assertThat(requests.single().userId).isEqualTo("user123")
        } finally {
            loading.countDown()
            coldTracker.close()
        }
    }

    @Test
    fun `track and token right after identify should go out identified`() = testScope.runTest {
        val requests = anonymousDevice()

        tracker.identify(Identify("u1"), null)
        assertThat(tracker.idOrNull).isEqualTo("u1")
        tracker.event(Event("login"))
        tracker.registerToken("token123")

        advanceUntilIdle()
        assertThat(requests.single { r -> r.activitiesList.any { it.hasTrack() } }.userId).isEqualTo("u1")
        assertThat(requests.single { r -> r.activitiesList.any { it.hasTokenRegister() } }.userId).isEqualTo("u1")
        assertThat(requests.none { it.userId.isEmpty() }).isTrue()
    }

    @Test
    fun `register in flight when the tracker closes should not confirm the token`() = testScope.runTest {
        val gate = CompletableDeferred<Unit>()
        coEvery { mockClient.activity(any()) } coAnswers {
            withContext(NonCancellable) { gate.await() }
            Api.Response.getDefaultInstance()
        }
        val closing = Tracker(
            trackerOffline, mockClient, ActivityMapper(context), AnonymousState(context),
            scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()),
        )
        closing.id = "user123"
        closing.registerToken("token123")
        runCurrent()

        closing.close()
        gate.complete(Unit)

        advanceUntilIdle()
        assertThat(AnonymousState(context).confirmedUserId).isNull()
        assertThat(AnonymousState(context).confirmedToken).isNull()
    }

    @Test
    fun `logout during the identify request should not persist that user nor resend the token`() =
        testScope.runTest {
            val requests = anonymousDevice()
            AnonymousState(context).lastToken = "token123"

            tracker.identify(Identify("u1"), null)
            tracker.logout()

            advanceUntilIdle()
            verify(exactly = 0) { trackerOffline.identify(any(), any()) }
            assertThat(requests.none { r -> r.activitiesList.any { it.hasTokenRegister() } }).isTrue()
        }

    @Test
    fun `blank stored identify should be treated as absent and track goes out anonymous`() = testScope.runTest {
        val requests = anonymousDevice()
        every { trackerOffline.getIdentify() } returns storedIdentify().copy(id = "")
        val coldTracker = Tracker(trackerOffline, mockClient, ActivityMapper(context), AnonymousState(context), scope = testScope)

        assertThat(coldTracker.awaitId()).isNull()
        coldTracker.event(Event("purchase"))

        advanceUntilIdle()
        val request = requests.single()
        assertThat(request.userId).isEmpty()
        assertThat(request.activitiesList.first().hasIdentify()).isTrue()
    }

    @Test
    fun `identify should not resend a token already confirmed for that user`() = testScope.runTest {
        val requests = anonymousDevice()
        tracker.id = "user123"
        tracker.registerToken("token123")
        advanceUntilIdle()

        tracker.identify(Identify("user123"), null)
        advanceUntilIdle()
        assertThat(requests.count { r -> r.activitiesList.any { it.hasTokenRegister() } }).isEqualTo(1)

        tracker.identify(Identify("u2"), null)
        advanceUntilIdle()
        assertThat(requests.last().userId).isEqualTo("u2")
        assertThat(requests.last().activitiesList.single().hasTokenRegister()).isTrue()
    }

    @Test
    fun `identify after logout should resend the token even for the same user`() = testScope.runTest {
        val requests = anonymousDevice()
        tracker.id = "user123"
        tracker.registerToken("token123")
        advanceUntilIdle()
        tracker.logout()
        tracker.registerToken("token123")
        advanceUntilIdle()

        tracker.identify(Identify("user123"), null)

        advanceUntilIdle()
        val resent = requests.last()
        assertThat(resent.userId).isEqualTo("user123")
        assertThat(resent.activitiesList.single().tokenRegister.token).isEqualTo("token123")
    }

    @Test
    fun `identify with blank id should fail without touching the state`() = testScope.runTest {
        val requests = anonymousDevice()
        var error: Throwable? = null

        tracker.identify(Identify(" ")) { _, e -> error = e }

        advanceUntilIdle()
        assertThat(error).isInstanceOf(IllegalArgumentException::class.java)
        assertThat(tracker.idOrNull).isNull()
        assertThat(requests).isEmpty()
        verify(exactly = 0) { trackerOffline.identify(any(), any()) }
    }

    @Test
    fun `identify right after logout should keep the new identify on disk`() = testScope.runTest {
        anonymousDevice()
        every { trackerOffline.getIdentify() } returns storedIdentify()
        tracker.id = "user123"

        tracker.logout()
        tracker.identify(Identify("user123"), null)

        advanceUntilIdle()
        verify(exactly = 0) { trackerOffline.deleteIdentify() }
        verify { trackerOffline.identify(any(), true) }
    }

    @Test
    fun `identify of another user right after logout should clear the previous one from disk`() = testScope.runTest {
        anonymousDevice()
        every { trackerOffline.getIdentify() } returns storedIdentify()
        tracker.id = "user123"

        tracker.logout()
        tracker.identify(Identify("u2"), null)

        advanceUntilIdle()
        verify { trackerOffline.deleteIdentify() }
        verify { trackerOffline.identify(any(), true) }
    }

    @Test
    fun `unregisterToken should clear the confirmed register so identify resends it`() = testScope.runTest {
        val requests = anonymousDevice()
        tracker.id = "user123"
        tracker.registerToken("token123")
        advanceUntilIdle()
        tracker.unregisterToken("token123")
        advanceUntilIdle()
        tracker.logout()
        tracker.registerToken("token123")
        advanceUntilIdle()

        tracker.identify(Identify("user123"), null)

        advanceUntilIdle()
        val resent = requests.last()
        assertThat(resent.userId).isEqualTo("user123")
        assertThat(resent.activitiesList.single().tokenRegister.token).isEqualTo("token123")
    }

    @Test
    fun `logout before the stored identify loads should not restore it`() = testScope.runTest {
        every { trackerOffline.getIdentify() } returns storedIdentify()
        val coldTracker = Tracker(trackerOffline, mockClient, ActivityMapper(context), AnonymousState(context), scope = testScope)

        coldTracker.logout()

        assertThat(coldTracker.awaitId()).isNull()
    }

    @Test
    fun `concurrent anonymous calls should send the anonymous identify once`() = testScope.runTest {
        val requests = anonymousDevice()
        coEvery { mockClient.activity(capture(requests)) } coAnswers {
            delay(100)
            Api.Response.getDefaultInstance()
        }

        tracker.event(Event("purchase"))
        tracker.registerToken("token123")

        advanceUntilIdle()
        assertThat(requests).hasSize(2)
        assertThat(requests.count { r -> r.activitiesList.any { it.hasIdentify() } }).isEqualTo(1)
    }

    @Test
    fun `anonymous track that fails should be queued as anonymous`() = testScope.runTest {
        anonymousDevice()
        coEvery { mockClient.activity(any()) } throws Exception("err")

        tracker.event(Event("purchase"))

        advanceUntilIdle()
        verify { trackerOffline.event(any(), any(), any(), true) }
    }

    @Test
    fun `anonymous identify should go with the first anonymous call only`() = testScope.runTest {
        val requests = anonymousDevice()

        tracker.event(Event("first"))
        advanceUntilIdle()
        tracker.event(Event("second"))
        advanceUntilIdle()

        val first = requests[0].activitiesList
        assertThat(first.first().hasIdentify()).isTrue()
        val customData = first.first().identify.customDataMap
        assertThat(customData.keys).containsExactly("device_model", "sdk_version")
        assertThat(customData["sdk_version"]?.single?.stringValue).isEqualTo(BuildConfig.DITO_SDK_VERSION)
        assertThat(first.last().hasTrack()).isTrue()
        assertThat(requests[1].activitiesList.none { it.hasIdentify() }).isTrue()
    }

    @Test
    fun `failed anonymous identify should be sent again on the next call`() = testScope.runTest {
        val requests = anonymousDevice()
        var calls = 0
        coEvery { mockClient.activity(capture(requests)) } answers {
            if (calls++ == 0) throw Exception("err")
            Api.Response.getDefaultInstance()
        }

        tracker.event(Event("first"))
        advanceUntilIdle()
        tracker.event(Event("second"))
        advanceUntilIdle()

        assertThat(requests).hasSize(2)
        assertThat(requests[1].activitiesList.first().hasIdentify()).isTrue()
    }

    @Test
    fun `anonymous identify should be sent again when the sdk version changes`() = testScope.runTest {
        val requests = anonymousDevice()
        AnonymousState(context).identifyMark = "device-1|0.0.0-antiga"

        tracker.event(Event("purchase"))

        advanceUntilIdle()
        assertThat(requests.single().activitiesList.first().hasIdentify()).isTrue()
    }

    @Test
    fun `anonymous identify should not be sent with a logged in user`() = testScope.runTest {
        val requests = anonymousDevice()
        tracker.id = "user123"

        tracker.event(Event("purchase"))

        advanceUntilIdle()
        assertThat(requests.single().activitiesList.none { it.hasIdentify() }).isTrue()
        assertThat(AnonymousState(context).identifyMark).isNull()
    }

    @Test
    fun `without android id, logged out track is queued as anonymous and token fails`() = testScope.runTest {
        setAndroidId("")
        every { trackerOffline.getIdentify() } returns null
        var registerError: Throwable? = null
        var unregisterError: Throwable? = null

        tracker.event(Event("purchase"))
        tracker.registerToken("token123") { _, e -> registerError = e }
        tracker.unregisterToken("token123") { _, e -> unregisterError = e }

        advanceUntilIdle()
        coVerify(exactly = 0) { mockClient.activity(any()) }
        verify { trackerOffline.event(any(), any(), any(), true) }
        assertThat(registerError).isInstanceOf(IllegalStateException::class.java)
        assertThat(unregisterError).isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun `last registered token should be sent again after identify`() = testScope.runTest {
        val requests = anonymousDevice()
        tracker.registerToken("token123")
        advanceUntilIdle()

        tracker.identify(Identify("user123"), null)

        advanceUntilIdle()
        val resent = requests.last()
        assertThat(resent.userId).isEqualTo("user123")
        assertThat(resent.device.token).isEqualTo("token123")
        assertThat(resent.activitiesList.single().tokenRegister.token).isEqualTo("token123")
    }

    @Test
    fun `unregisterToken of the last token should stop the resend after identify`() = testScope.runTest {
        val requests = anonymousDevice()
        tracker.registerToken("token123")
        advanceUntilIdle()
        tracker.unregisterToken("token123")
        advanceUntilIdle()

        tracker.identify(Identify("user123"), null)

        advanceUntilIdle()
        assertThat(AnonymousState(context).lastToken).isNull()
        assertThat(requests.filter { it.userId == "user123" }.none { r -> r.activitiesList.any { it.hasTokenRegister() } })
            .isTrue()
    }

    @Test
    fun `awaitId should wait for the persisted identify to load`() = testScope.runTest {
        every { trackerOffline.getIdentify() } returns IdentifyOff(
            id = "user123",
            name = null,
            email = null,
            gender = null,
            birthday = null,
            location = null,
            customDataJson = null,
            send = true,
        )
        val coldTracker = Tracker(trackerOffline, mockClient, ActivityMapper(context), AnonymousState(context), scope = testScope)
        // Leitura direta ainda não vê nada: é este instante que o flush no cold start pegava.
        assertThat(coldTracker.idOrNull).isNull()

        assertThat(coldTracker.awaitId()).isEqualTo("user123")
    }

    @Test
    fun `track queued with a never sent identify restored from disk should have no owner`() = testScope.runTest {
        every { trackerOffline.getIdentify() } returns storedIdentify().copy(send = false)
        coEvery { mockClient.activity(any()) } throws Exception("err")
        val coldTracker = Tracker(trackerOffline, mockClient, ActivityMapper(context), AnonymousState(context), scope = testScope)

        coldTracker.event(Event("purchase"))
        advanceUntilIdle()

        verify { trackerOffline.event(any(), any(), any(), false, null) }
        assertThat(AnonymousState(context).identifiedUserId).isNull()
    }

    @Test
    fun `track queued with a sent identify restored from disk should be owned by that user`() = testScope.runTest {
        // Instalação vinda da 3.8.0: identify enviado no disco e nada ainda nas preferências.
        every { trackerOffline.getIdentify() } returns storedIdentify()
        coEvery { mockClient.activity(any()) } throws Exception("err")
        val coldTracker = Tracker(trackerOffline, mockClient, ActivityMapper(context), AnonymousState(context), scope = testScope)

        coldTracker.event(Event("purchase"))
        advanceUntilIdle()

        verify { trackerOffline.event(any(), any(), any(), false, "user123") }
        assertThat(AnonymousState(context).identifiedUserId).isEqualTo("user123")
    }

    @Test
    fun `awaitId should not overwrite an identify set while loading`() = testScope.runTest {
        every { trackerOffline.getIdentify() } returns IdentifyOff(
            id = "stale-user",
            name = null,
            email = null,
            gender = null,
            birthday = null,
            location = null,
            customDataJson = null,
            send = true,
        )
        val coldTracker = Tracker(trackerOffline, mockClient, ActivityMapper(context), AnonymousState(context), scope = testScope)
        coldTracker.id = "fresh-user"

        assertThat(coldTracker.awaitId()).isEqualTo("fresh-user")
    }

    @Test
    fun `notificationClick should not call client when reference is empty`() = testScope.runTest {
        tracker.id = "user123"

        tracker.notificationClick("", "", "")

        delay(500)
        coVerify(exactly = 0) { mockClient.activity(any()) }
    }

    @Test
    fun `notificationClick should call client with parameters`() = testScope.runTest {
        tracker.id = "user123"

        tracker.notificationClick("notif123", "ref123", "user123")

        advanceUntilIdle()
        coVerify { mockClient.activity(any()) }
    }

    @Test
    fun `notificationClick should save offline on API error`() = testScope.runTest {
        tracker.id = "user123"
        coEvery { mockClient.activity(any()) } throws Exception("err")

        tracker.notificationClick("notif123", "ref123", "user123")

        delay(500)
        verify { trackerOffline.notificationRead(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `notificationClick should persist action data offline on API error`() = testScope.runTest {
        tracker.id = "user123"
        coEvery { mockClient.activity(any()) } throws Exception("err")
        val actionData = mapOf("action_id" to "botao_1", "action_label" to "Botão 1")

        tracker.notificationClick("notif123", "ref123", "user123", actionData)

        delay(500)
        verify { trackerOffline.notificationRead(any(), "notif123", "user123", any(), actionData) }
    }

    @Test
    fun `notificationReceived should queue delivery event on API error`() = testScope.runTest {
        tracker.id = "user123"
        coEvery { mockClient.activity(any()) } throws Exception("err")

        tracker.notificationReceived(notificationReadData())

        advanceUntilIdle()
        // Antes disto a exceção era engolida por um catch vazio: a entrega perdida não deixava
        // fila nem log, e era indistinguível de uma entrega bem-sucedida.
        verify { trackerOffline.event(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `notificationReceived should not identify the device`() = testScope.runTest {
        coEvery { mockClient.activity(any()) } throws Exception("err")

        tracker.notificationReceived(notificationReadData())

        advanceUntilIdle()
        assertThat(tracker.idOrNull).isNull()
        verify(exactly = 0) { trackerOffline.identify(any(), any()) }
    }

    @Test
    fun `notificationReceived failure of the device user should queue the delivery as anonymous`() =
        testScope.runTest {
            anonymousDevice()
            coEvery { mockClient.activity(any()) } throws Exception("err")

            tracker.notificationReceived(notificationReadData(userId = sha1Hex("device-1")))

            advanceUntilIdle()
            verify { trackerOffline.event(any(), any(), any(), true, null) }
        }

    @Test
    fun `anonymous push without android id should not call ingest and be queued`() = testScope.runTest {
        setAndroidId("")

        tracker.notificationReceived(notificationReadData(userId = sha1Hex("")))

        advanceUntilIdle()
        coVerify(exactly = 0) { mockClient.activity(any()) }
        // Linha nova na fila (retry 0); sem device_id a passada nem a toca.
        verify(exactly = 1) { trackerOffline.event(any(), any(), any(), false, sha1Hex("")) }
    }

    @Test
    fun `notificationReceived failure of another user without login should be queued with the push user`() =
        testScope.runTest {
            anonymousDevice()
            coEvery { mockClient.activity(any()) } throws Exception("err")

            tracker.notificationReceived(notificationReadData(userId = "user123"))

            advanceUntilIdle()
            verify { trackerOffline.event(any(), any(), any(), false, "user123") }
        }

    @Test
    fun `notificationReceived failure of another user with login should be queued with the push user`() =
        testScope.runTest {
            anonymousDevice()
            tracker.id = "other-user"
            coEvery { mockClient.activity(any()) } throws Exception("err")

            tracker.notificationReceived(notificationReadData(userId = "user123"))

            advanceUntilIdle()
            verify { trackerOffline.event(any(), any(), any(), false, "user123") }
        }

    @Test
    fun `notificationReceived without login and without android id should be queued with the push user`() =
        testScope.runTest {
            setAndroidId("")

            tracker.notificationReceived(notificationReadData(userId = "user123"))

            advanceUntilIdle()
            coVerify(exactly = 0) { mockClient.activity(any()) }
            verify { trackerOffline.event(any(), any(), any(), false, "user123") }
        }

    @Test
    fun `notificationReceived failure with login should queue the delivery with owner`() = testScope.runTest {
        anonymousDevice()
        tracker.id = "user123"
        coEvery { mockClient.activity(any()) } throws Exception("err")

        tracker.notificationReceived(notificationReadData())

        advanceUntilIdle()
        verify { trackerOffline.event(any(), any(), any(), false, "user123") }
    }

    @Test
    fun `notificationReceived should not queue anything on success`() = testScope.runTest {
        tracker.notificationReceived(notificationReadData())

        advanceUntilIdle()
        coVerify { mockClient.activity(any()) }
        verify(exactly = 0) { trackerOffline.event(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `notificationReceived should send a push receipt with the notification info`() = testScope.runTest {
        val requests = anonymousDevice()

        tracker.notificationReceived(notificationReadData())

        advanceUntilIdle()
        val request = requests.single()
        assertThat(request.userId).isEqualTo("user123")
        assertThat(request.activitiesList.first().hasIdentify()).isTrue()
        assertThat(request.activitiesList.none { it.hasTrack() }).isTrue()
        val info = request.activitiesList.single { it.hasTrackPushReceipt() }.trackPushReceipt.notification
        assertThat(info.notificationId).isEqualTo("notif123")
        assertThat(info.dispatchId).isEqualTo("log123")
        assertThat(info.name).isEqualTo("campanha")
        assertThat(info.identifier).isEqualTo("user123")
        assertThat(info.channel).isEqualTo("mobile")
    }

    @Test
    fun `notificationReceived without notification id should not send nor queue`() = testScope.runTest {
        tracker.id = "user123"

        tracker.notificationReceived(notificationReadData().copy(notificationId = ""))

        advanceUntilIdle()
        coVerify(exactly = 0) { mockClient.activity(any()) }
        verify(exactly = 0) { trackerOffline.event(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `notificationClick should send dispatch id, name and channel`() = testScope.runTest {
        val requests = anonymousDevice()

        tracker.notificationClick("notif123", "ref123", "user123", logId = "log123", notificationName = "campanha")

        advanceUntilIdle()
        val info = requests.single().activitiesList.single().trackPushClick.notification
        assertThat(info.dispatchId).isEqualTo("log123")
        assertThat(info.name).isEqualTo("campanha")
        assertThat(info.channel).isEqualTo("mobile")
    }

    @Test
    fun `notificationClick failure should queue log id and name`() = testScope.runTest {
        coEvery { mockClient.activity(any()) } throws Exception("err")

        tracker.notificationClick("notif123", "ref123", "user123", logId = "log123", notificationName = "campanha")

        advanceUntilIdle()
        verify { trackerOffline.notificationRead(any(), "notif123", "user123", any(), emptyMap(), "log123", "campanha") }
    }

    @Test
    fun `identify without android id should not call ingest and keep the identify to resend`() = testScope.runTest {
        setAndroidId("")
        var error: Throwable? = null

        tracker.identify(Identify("user123")) { _, e -> error = e }

        advanceUntilIdle()
        coVerify(exactly = 0) { mockClient.activity(any()) }
        verify { trackerOffline.identify(any(), false) }
        assertThat(error).isInstanceOf(DeviceIdUnavailableException::class.java)
        assertThat(tracker.idOrNull).isEqualTo("user123")
    }

    @Test
    fun `logged in track without android id should not call ingest and be queued with owner`() = testScope.runTest {
        setAndroidId("")
        tracker.id = "user123"
        AnonymousState(context).identifiedUserId = "user123"
        var status: Tracker.OperationStatus? = null

        tracker.event(Event("purchase")) { s, _ -> status = s }

        advanceUntilIdle()
        coVerify(exactly = 0) { mockClient.activity(any()) }
        verify { trackerOffline.event(any(), any(), any(), false, "user123") }
        assertThat(status).isEqualTo(Tracker.OperationStatus.SAVED_LOCALLY)
    }

    @Test
    fun `logged in token without android id should fail in the callback without calling ingest`() =
        testScope.runTest {
            setAndroidId("")
            tracker.id = "user123"
            var registerError: Throwable? = null
            var unregisterError: Throwable? = null

            tracker.registerToken("token123") { _, e -> registerError = e }
            tracker.unregisterToken("token123") { _, e -> unregisterError = e }

            advanceUntilIdle()
            coVerify(exactly = 0) { mockClient.activity(any()) }
            assertThat(registerError).isInstanceOf(DeviceIdUnavailableException::class.java)
            assertThat(unregisterError).isInstanceOf(DeviceIdUnavailableException::class.java)
        }

    @Test
    fun `notificationClick without android id should not call ingest and be queued`() = testScope.runTest {
        setAndroidId("")
        tracker.id = "user123"

        tracker.notificationClick("notif123", "ref123", "user123")

        advanceUntilIdle()
        coVerify(exactly = 0) { mockClient.activity(any()) }
        verify { trackerOffline.notificationRead(any(), "notif123", "user123", any(), any()) }
    }

    @Test
    fun `notificationReceived without android id should not call ingest and be queued with owner`() =
        testScope.runTest {
            setAndroidId("")
            tracker.id = "user123"

            tracker.notificationReceived(notificationReadData())

            advanceUntilIdle()
            coVerify(exactly = 0) { mockClient.activity(any()) }
            verify { trackerOffline.event(any(), any(), any(), false, "user123") }
        }

    @Test
    fun `android id that shows up later should be used on the next call`() = testScope.runTest {
        val requests = anonymousDevice()
        setAndroidId("")
        tracker.id = "user123"
        tracker.event(Event("first"))
        advanceUntilIdle()

        setAndroidId("device-1")
        tracker.event(Event("second"))

        advanceUntilIdle()
        assertThat(requests.single().device.deviceId).isEqualTo("device-1")
    }

    @Test
    fun `register in flight during logout should not confirm the token, so the next login resends it`() =
        testScope.runTest {
            val requests = anonymousDevice()
            val hold = CompletableDeferred<Unit>()
            coEvery { mockClient.activity(capture(requests)) } coAnswers {
                if (requests.size == 1) hold.await()
                Api.Response.getDefaultInstance()
            }
            tracker.id = "user123"
            tracker.registerToken("token123")
            advanceUntilIdle()

            tracker.logout()
            advanceUntilIdle()
            hold.complete(Unit)
            advanceUntilIdle()

            assertThat(AnonymousState(context).confirmedUserId).isNull()
            tracker.identify(Identify("user123"), null)
            advanceUntilIdle()
            val resent = requests.last()
            assertThat(resent.userId).isEqualTo("user123")
            assertThat(resent.activitiesList.single().tokenRegister.token).isEqualTo("token123")
        }

    @Test
    fun `unregisterToken without android id should keep the local token state`() = testScope.runTest {
        setAndroidId("")
        val state = AnonymousState(context)
        state.lastToken = "token123"
        state.setConfirmed("user123", "token123")
        tracker.id = "user123"
        var error: Throwable? = null

        tracker.unregisterToken("token123") { _, e -> error = e }

        advanceUntilIdle()
        assertThat(error).isInstanceOf(DeviceIdUnavailableException::class.java)
        coVerify(exactly = 0) { mockClient.activity(any()) }
        assertThat(state.lastToken).isEqualTo("token123")
        assertThat(state.confirmedUserId).isEqualTo("user123")
        assertThat(state.confirmedToken).isEqualTo("token123")
    }

    @Test
    fun `android id showing up during an anonymous call should not resend the anonymous identify`() =
        testScope.runTest {
            val requests = anonymousDevice()
            val mapper = spyk(ActivityMapper(context))
            every { mapper.deviceId } returnsMany listOf("", "device-1")
            val anonTracker = Tracker(trackerOffline, mockClient, mapper, AnonymousState(context), scope = testScope)

            anonTracker.event(Event("first"))
            advanceUntilIdle()
            anonTracker.event(Event("second"))
            advanceUntilIdle()
            anonTracker.event(Event("third"))
            advanceUntilIdle()

            assertThat(requests.count { r -> r.activitiesList.any { it.hasIdentify() } }).isEqualTo(1)
            assertThat(AnonymousState(context).identifyMark).isEqualTo("device-1|${BuildConfig.DITO_SDK_VERSION}")
        }

    @Test
    fun `live track with a pending identify of the same user should carry the identify first`() =
        testScope.runTest {
            val requests = anonymousDevice()
            var stored = storedIdentify().copy(send = false)
            every { trackerOffline.getIdentify() } answers { stored }
            every { trackerOffline.updateIdentify(any(), any()) } answers { stored = stored.copy(send = secondArg()) }
            tracker.id = "user123"

            tracker.event(Event("first"))
            advanceUntilIdle()
            tracker.event(Event("second"))
            advanceUntilIdle()

            val first = requests[0]
            assertThat(first.userId).isEqualTo("user123")
            assertThat(first.activitiesList.map { it.hasIdentify() }).containsExactly(true, false).inOrder()
            verify { trackerOffline.updateIdentify("user123", true) }
            assertThat(requests[1].activitiesList.none { it.hasIdentify() }).isTrue()
        }

    @Test
    fun `track during the identify request should carry the new identify, not an older pending one`() =
        testScope.runTest {
            val requests = anonymousDevice()
            // identify(user123, email antigo) falhou e ficou pendente no disco.
            var stored: IdentifyOff? = storedIdentify().copy(email = "antigo@x.com", send = false)
            every { trackerOffline.getIdentify() } answers { stored }
            every { trackerOffline.identify(any(), any()) } answers {
                stored = storedIdentify().copy(id = firstArg<Identify>().id, email = firstArg<Identify>().email, send = secondArg())
            }
            every { trackerOffline.updateIdentify(any(), any()) } answers { stored = stored?.copy(send = secondArg()) }
            val hold = CompletableDeferred<Unit>()
            coEvery { mockClient.activity(capture(requests)) } coAnswers {
                if (requests.size == 1) hold.await()
                Api.Response.getDefaultInstance()
            }
            tracker.id = "user123"

            tracker.identify(Identify("user123").apply { email = "novo@x.com" }, null)
            advanceUntilIdle()
            tracker.event(Event("purchase"))
            advanceUntilIdle()
            hold.complete(Unit)
            advanceUntilIdle()

            val track = requests.single { r -> r.activitiesList.any { it.hasTrack() } }
            assertThat(track.activitiesList.first().identify.email).isEqualTo("novo@x.com")
            assertThat(stored?.email).isEqualTo("novo@x.com")
            assertThat(stored?.send).isTrue()
        }

    @Test
    fun `track that runs before the identify coroutine should still carry the new identify`() = testScope.runTest {
        val requests = anonymousDevice()
        var stored: IdentifyOff? = storedIdentify().copy(email = "antigo@x.com", send = false)
        every { trackerOffline.getIdentify() } answers { stored }
        every { trackerOffline.identify(any(), any()) } answers {
            stored = storedIdentify().copy(id = firstArg<Identify>().id, email = firstArg<Identify>().email, send = secondArg())
        }
        every { trackerOffline.updateIdentify(any(), any()) } answers { stored = stored?.copy(send = secondArg()) }
        val hold = CompletableDeferred<Unit>()
        coEvery { mockClient.activity(capture(requests)) } coAnswers {
            if (requests.size == 1) hold.await()
            Api.Response.getDefaultInstance()
        }

        // A coroutine do track entra na fila antes da do identify.
        tracker.event(Event("purchase"))
        tracker.identify(Identify("user123").apply { email = "novo@x.com" }, null)
        advanceUntilIdle()
        hold.complete(Unit)
        advanceUntilIdle()

        val track = requests.single { r -> r.activitiesList.any { it.hasTrack() } }
        assertThat(track.userId).isEqualTo("user123")
        assertThat(track.activitiesList.first().identify.email).isEqualTo("novo@x.com")
    }

    @Test
    fun `older identify of the same user failing after the newer one should not overwrite it on disk`() =
        testScope.runTest {
            val requests = anonymousDevice()
            var stored: IdentifyOff? = null
            every { trackerOffline.getIdentify() } answers { stored }
            every { trackerOffline.identify(any(), any()) } answers {
                stored = storedIdentify().copy(id = firstArg<Identify>().id, email = firstArg<Identify>().email, send = secondArg())
            }
            val hold = CompletableDeferred<Unit>()
            coEvery { mockClient.activity(capture(requests)) } coAnswers {
                if (requests.size == 1) {
                    hold.await()
                    throw Exception("timeout")
                }
                Api.Response.getDefaultInstance()
            }

            tracker.identify(Identify("user123").apply { email = "antigo@x.com" }, null)
            advanceUntilIdle()
            tracker.identify(Identify("user123").apply { email = "novo@x.com" }, null)
            advanceUntilIdle()
            hold.complete(Unit)
            advanceUntilIdle()

            assertThat(stored?.email).isEqualTo("novo@x.com")
            assertThat(stored?.send).isTrue()
        }

    @Test
    fun `live track should not carry a pending identify of another user`() = testScope.runTest {
        val requests = anonymousDevice()
        every { trackerOffline.getIdentify() } returns storedIdentify().copy(id = "other-user", send = false)
        tracker.id = "user123"

        tracker.event(Event("purchase"))

        advanceUntilIdle()
        assertThat(requests.single().activitiesList.none { it.hasIdentify() }).isTrue()
        verify(exactly = 0) { trackerOffline.updateIdentify(any(), any()) }
    }

    @Test
    fun `live track should go out with the createdAt informed by the app`() = testScope.runTest {
        val requests = anonymousDevice()
        tracker.id = "user123"
        val event = Event("purchase").apply { createdAt = "2026-11-27T10:00:00.250-0300" }

        tracker.event(event)
        advanceUntilIdle()

        val sent = requests.single().activitiesList.single().timestamp
        assertThat(java.time.Instant.ofEpochSecond(sent.seconds, sent.nanos.toLong()))
            .isEqualTo(java.time.Instant.parse("2026-11-27T13:00:00.250Z"))
    }

    @Test
    fun `live track without createdAt should go out with the current time`() = testScope.runTest {
        val requests = anonymousDevice()
        tracker.id = "user123"
        val before = java.time.Instant.now().epochSecond

        tracker.event(Event("purchase").apply { createdAt = null })
        advanceUntilIdle()

        assertThat(requests.single().activitiesList.single().timestamp.seconds).isAtLeast(before)
    }

    @Test
    fun `failed track should queue the same time it sent, without changing the app event`() = testScope.runTest {
        val requests = anonymousDevice()
        coEvery { mockClient.activity(capture(requests)) } throws Exception("err")
        tracker.id = "user123"
        AnonymousState(context).identifiedUserId = "user123"
        val event = Event("purchase")

        tracker.event(event)
        advanceUntilIdle()

        val queuedAt = slot<String>()
        verify { trackerOffline.event(event, any(), capture(queuedAt), false, "user123") }
        assertThat(instantOf(requests.single().activitiesList.single().timestamp))
            .isEqualTo(parseISO(queuedAt.captured)!!.toInstant())
        assertThat(event.createdAt).isNull()
    }

    @Test
    fun `failed track with the app createdAt should queue that time`() = testScope.runTest {
        coEvery { mockClient.activity(any()) } throws Exception("err")
        tracker.id = "user123"
        AnonymousState(context).identifiedUserId = "user123"

        tracker.event(Event("purchase").apply { createdAt = "2026-11-27T10:00:00.250-0300" })
        advanceUntilIdle()

        verify { trackerOffline.event(any(), any(), "2026-11-27T10:00:00.250-0300", false, "user123") }
    }

    @Test
    fun `reused event should go out with the time of each track`() = testScope.runTest {
        val requests = anonymousDevice()
        tracker.id = "user123"
        val event = Event("abriu-app")

        tracker.event(event)
        advanceUntilIdle()
        Thread.sleep(5)
        tracker.event(event)
        advanceUntilIdle()

        val (first, second) = requests.map { instantOf(it.activitiesList.single().timestamp) }
        assertThat(second).isGreaterThan(first)
        assertThat(event.createdAt).isNull()
    }

    @Test
    fun `failed receipt should queue the arrival time it sent`() = testScope.runTest {
        val requests = anonymousDevice()
        coEvery { mockClient.activity(capture(requests)) } throws Exception("err")
        tracker.id = "user123"

        tracker.notificationReceived(notificationReadData())
        advanceUntilIdle()

        val queuedAt = slot<String>()
        verify { trackerOffline.event(any(), any(), capture(queuedAt), false, "user123") }
        val receipt = requests.single().activitiesList.single { it.hasTrackPushReceipt() }
        assertThat(instantOf(receipt.timestamp)).isEqualTo(parseISO(queuedAt.captured)!!.toInstant())
    }

    @Test
    fun `failed click should queue the click time it sent`() = testScope.runTest {
        val requests = anonymousDevice()
        coEvery { mockClient.activity(capture(requests)) } throws Exception("err")

        tracker.notificationClick("notif123", "ref123", "user123")
        advanceUntilIdle()

        val clickedAt = slot<String>()
        verify { trackerOffline.notificationRead(any(), "notif123", "user123", capture(clickedAt), any(), any(), any()) }
        val click = requests.single().activitiesList.single()
        assertThat(instantOf(click.timestamp)).isEqualTo(parseISO(clickedAt.captured)!!.toInstant())
    }

    @Test
    fun `live track success should flush the offline queue`() = testScope.runTest {
        val retry = mockRetry()

        tracker.event(Event("purchase"))
        advanceUntilIdle()

        verify(exactly = 1) { retry.uploadEventsAfterLiveSuccess() }
    }

    @Test
    fun `live receipt success should flush the offline queue`() = testScope.runTest {
        val retry = mockRetry()

        tracker.notificationReceived(notificationReadData())
        advanceUntilIdle()

        verify(exactly = 1) { retry.uploadEventsAfterLiveSuccess() }
    }

    @Test
    fun `live click success should flush the offline queue`() = testScope.runTest {
        val retry = mockRetry()

        tracker.notificationClick("notif123", "ref123", "user123")
        advanceUntilIdle()

        verify(exactly = 1) { retry.uploadEventsAfterLiveSuccess() }
    }

    @Test
    fun `failed live track should be queued and not flush the offline queue`() = testScope.runTest {
        val retry = mockRetry()
        coEvery { mockClient.activity(any()) } throws Exception("err")

        tracker.event(Event("purchase"))
        advanceUntilIdle()

        verify { trackerOffline.event(any(), any(), any(), any(), any()) }
        verify(exactly = 0) { retry.uploadEventsAfterLiveSuccess() }
    }

    @Test
    fun `failed live receipt should be queued and not flush the offline queue`() = testScope.runTest {
        val retry = mockRetry()
        coEvery { mockClient.activity(any()) } throws Exception("err")

        tracker.notificationReceived(notificationReadData())
        advanceUntilIdle()

        verify { trackerOffline.event(any(), any(), any(), any(), any()) }
        verify(exactly = 0) { retry.uploadEventsAfterLiveSuccess() }
    }

    @Test
    fun `failed live click should be queued and not flush the offline queue`() = testScope.runTest {
        val retry = mockRetry()
        coEvery { mockClient.activity(any()) } throws Exception("err")

        tracker.notificationClick("notif123", "ref123", "user123")
        advanceUntilIdle()

        verify { trackerOffline.notificationRead(any(), any(), any(), any(), any(), any(), any()) }
        verify(exactly = 0) { retry.uploadEventsAfterLiveSuccess() }
    }

    @Test
    fun `queue resend through send should not request another pass`() = testScope.runTest {
        val retry = mockRetry()
        val activity = ActivityMapper(context).mapTrack(Event("purchase"), "a1", "2026-11-27T10:00:00-0300")

        tracker.send(null, listOf(activity), null)
        advanceUntilIdle()

        coVerify { mockClient.activity(any()) }
        verify(exactly = 0) { retry.uploadEventsAfterLiveSuccess() }
    }

    @Test
    fun `token confirmed more than 7 days ago should be pinged once and renew the date`() = testScope.runTest {
        val requests = confirmedToken("user123")
        clock += TOKEN_PING_INTERVAL_MS + 1

        tracker.pingTokenIfStale()

        advanceUntilIdle()
        val ping = requests.single()
        assertThat(ping.userId).isEqualTo("user123")
        assertThat(ping.device.token).isEqualTo("token123")
        assertThat(ping.activitiesList.single().hasTokenRegister()).isFalse()
        assertThat(ping.activitiesList.single().tokenPing.token).isEqualTo("token123")
        assertThat(AnonymousState(context).confirmedAt).isEqualTo(clock)
    }

    @Test
    fun `token confirmed up to exactly 7 days ago should not be pinged`() = testScope.runTest {
        val requests = confirmedToken("user123")
        val confirmedAt = clock

        clock += TOKEN_PING_INTERVAL_MS - 1
        tracker.pingTokenIfStale()
        advanceUntilIdle()
        clock += 1
        tracker.pingTokenIfStale()
        advanceUntilIdle()
        assertThat(requests).isEmpty()
        assertThat(AnonymousState(context).confirmedAt).isEqualTo(confirmedAt)

        clock += 1
        tracker.pingTokenIfStale()
        advanceUntilIdle()
        assertThat(requests.single().activitiesList.single().tokenPing.token).isEqualTo("token123")
    }

    @Test
    fun `anonymous token confirmed more than 7 days ago should be pinged through the anonymous path`() =
        testScope.runTest {
            val requests = confirmedToken(null)
            clock += TOKEN_PING_INTERVAL_MS + 1

            tracker.pingTokenIfStale()

            advanceUntilIdle()
            val ping = requests.single()
            assertThat(ping.userId).isEmpty()
            assertThat(ping.device.token).isEqualTo("token123")
            assertThat(ping.activitiesList.single().tokenPing.token).isEqualTo("token123")
            assertThat(AnonymousState(context).confirmedAt).isEqualTo(clock)
        }

    @Test
    fun `token date in the future should count as stale, ping and be written again`() = testScope.runTest {
        val requests = confirmedToken("user123")
        clock -= 24 * 60 * 60 * 1000L

        tracker.pingTokenIfStale()

        advanceUntilIdle()
        assertThat(requests.single().userId).isEqualTo("user123")
        assertThat(requests.single().activitiesList.single().tokenPing.token).isEqualTo("token123")
        assertThat(AnonymousState(context).confirmedAt).isEqualTo(clock)
    }

    @Test
    fun `unregisterToken during a ping in flight should go after it and stop the next ping`() = testScope.runTest {
        val requests = confirmedToken("user123")
        clock += TOKEN_PING_INTERVAL_MS + 1
        val gate = CompletableDeferred<Unit>()
        coEvery { mockClient.activity(capture(requests)) } coAnswers {
            if (requests.size == 1) gate.await()
            Api.Response.getDefaultInstance()
        }

        tracker.pingTokenIfStale()
        runCurrent()
        tracker.unregisterToken("token123")
        runCurrent()
        assertThat(requests).hasSize(1)
        gate.complete(Unit)
        advanceUntilIdle()

        assertThat(requests.map { r -> r.activitiesList.single().let { it.hasTokenPing() to it.hasTokenUnregister() } })
            .containsExactly(true to false, false to true).inOrder()
        assertThat(requests.last().activitiesList.single().tokenUnregister.token).isEqualTo("token123")
        clock += TOKEN_PING_INTERVAL_MS + 1
        tracker.pingTokenIfStale()
        advanceUntilIdle()
        assertThat(requests).hasSize(2)
    }

    @Test
    fun `stale check without a token should not ping`() = testScope.runTest {
        val requests = anonymousDevice()
        tracker.id = "user123"
        clock += TOKEN_PING_INTERVAL_MS + 1

        tracker.pingTokenIfStale()

        advanceUntilIdle()
        assertThat(requests).isEmpty()
    }

    @Test
    fun `stale check with a token other than the confirmed one should not ping`() = testScope.runTest {
        val requests = confirmedToken("user123")
        AnonymousState(context).lastToken = "token456"
        clock += TOKEN_PING_INTERVAL_MS + 1

        tracker.pingTokenIfStale()

        advanceUntilIdle()
        assertThat(requests).isEmpty()
    }

    @Test
    fun `stale check of a token confirmed for another user should not ping`() = testScope.runTest {
        val requests = confirmedToken("user123")
        tracker.id = "u2"
        clock += TOKEN_PING_INTERVAL_MS + 1

        tracker.pingTokenIfStale()

        advanceUntilIdle()
        assertThat(requests).isEmpty()
    }

    @Test
    fun `confirmation from before the date existed should ping once`() = testScope.runTest {
        val requests = anonymousDevice()
        context.getSharedPreferences("dito-anonymous", Context.MODE_PRIVATE).edit()
            .putString("last_push_token", "token123")
            .putString("confirmed_register_user_id", "user123")
            .putString("confirmed_register_token", "token123")
            .commit()
        tracker.id = "user123"

        tracker.pingTokenIfStale()
        advanceUntilIdle()
        tracker.pingTokenIfStale()
        advanceUntilIdle()

        assertThat(requests.single().activitiesList.single().tokenPing.token).isEqualTo("token123")
        assertThat(AnonymousState(context).confirmedAt).isEqualTo(clock)
    }

    @Test
    fun `old anonymous token without confirmation should not ping`() = testScope.runTest {
        val requests = anonymousDevice()
        AnonymousState(context).lastToken = "token123"

        tracker.pingTokenIfStale()

        advanceUntilIdle()
        assertThat(requests).isEmpty()
    }

    @Test
    fun `failed ping should keep the date and be retried on the next check`() = testScope.runTest {
        val requests = confirmedToken("user123")
        val confirmedAt = clock
        clock += TOKEN_PING_INTERVAL_MS + 1
        coEvery { mockClient.activity(any()) } throws Exception("Network error")

        tracker.pingTokenIfStale()
        advanceUntilIdle()
        assertThat(AnonymousState(context).confirmedAt).isEqualTo(confirmedAt)
        verify(exactly = 0) { trackerOffline.event(any(), any(), any(), any(), any(), any()) }

        coEvery { mockClient.activity(capture(requests)) } returns Api.Response.getDefaultInstance()
        tracker.pingTokenIfStale()
        advanceUntilIdle()
        assertThat(requests.single().activitiesList.single().tokenPing.token).isEqualTo("token123")
        assertThat(AnonymousState(context).confirmedAt).isEqualTo(clock)
    }

    @Test
    fun `concurrent stale checks should send a single ping`() = testScope.runTest {
        val requests = confirmedToken("user123")
        clock += TOKEN_PING_INTERVAL_MS + 1

        tracker.pingTokenIfStale()
        tracker.pingTokenIfStale()

        advanceUntilIdle()
        assertThat(requests.single().activitiesList.single().tokenPing.token).isEqualTo("token123")
    }

    @Test
    fun `logout should clear the token date and stop the ping`() = testScope.runTest {
        val requests = confirmedToken("user123")
        tracker.logout()
        advanceUntilIdle()
        assertThat(AnonymousState(context).confirmedAt).isEqualTo(0L)
        clock += TOKEN_PING_INTERVAL_MS + 1

        tracker.pingTokenIfStale()

        advanceUntilIdle()
        assertThat(requests).isEmpty()
    }

    @Test
    fun `unregisterToken should clear the token date and stop the ping`() = testScope.runTest {
        val requests = confirmedToken("user123")
        tracker.unregisterToken("token123")
        advanceUntilIdle()
        requests.clear()
        assertThat(AnonymousState(context).confirmedAt).isEqualTo(0L)
        clock += TOKEN_PING_INTERVAL_MS + 1

        tracker.pingTokenIfStale()

        advanceUntilIdle()
        assertThat(requests).isEmpty()
    }

    @Test
    fun `registerToken of the same anonymous token should send nothing within 7 days`() = testScope.runTest {
        val requests = confirmedToken(null)
        clock += TOKEN_PING_INTERVAL_MS

        tracker.registerToken("token123")

        advanceUntilIdle()
        assertThat(requests).isEmpty()
    }

    @Test
    fun `registerToken of the same anonymous token after 7 days should go as ping`() = testScope.runTest {
        val requests = confirmedToken(null)
        clock += TOKEN_PING_INTERVAL_MS + 1

        tracker.registerToken("token123")

        advanceUntilIdle()
        val ping = requests.single()
        assertThat(ping.userId).isEmpty()
        assertThat(ping.activitiesList.single().tokenPing.token).isEqualTo("token123")
        assertThat(AnonymousState(context).confirmedAt).isEqualTo(clock)
    }

    @Test
    fun `anonymous confirmation should not count as confirmed for a user who logs in`() = testScope.runTest {
        val requests = confirmedToken(null)

        tracker.identify(Identify("user123"), null)

        advanceUntilIdle()
        assertThat(requests.last().userId).isEqualTo("user123")
        assertThat(requests.last().activitiesList.single().tokenRegister.token).isEqualTo("token123")
    }

    /** Token confirmado agora em [clock] para [userId] (null = anônimo); devolve os requests a partir daqui. */
    private fun TestScope.confirmedToken(userId: String?): MutableList<Api.Request> {
        val requests = anonymousDevice()
        tracker.id = userId
        tracker.registerToken("token123")
        advanceUntilIdle()
        val state = AnonymousState(context)
        assertThat(listOf(state.confirmedUserId, state.confirmedToken)).containsExactly(userId, "token123").inOrder()
        assertThat(state.confirmedAt).isEqualTo(clock)
        requests.clear()
        return requests
    }

    private fun mockRetry(): TrackerRetry = mockk<TrackerRetry>(relaxed = true).also { tracker.setTrackerRetry(it) }

    private fun instantOf(t: com.google.protobuf.Timestamp) = java.time.Instant.ofEpochSecond(t.seconds, t.nanos.toLong())

    private fun setAndroidId(value: String) {
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, value)
    }

    private fun anonymousDevice(): MutableList<Api.Request> {
        setAndroidId("device-1")
        every { trackerOffline.getIdentify() } returns null
        val requests = mutableListOf<Api.Request>()
        coEvery { mockClient.activity(capture(requests)) } returns Api.Response.getDefaultInstance()
        return requests
    }

    private fun storedIdentify() = IdentifyOff(
        id = "user123",
        name = null,
        email = null,
        gender = null,
        birthday = null,
        location = null,
        customDataJson = null,
        send = true,
    )

    private fun notificationReadData(userId: String = "user123") = Dito.NotificationReadData(
        notificationId = "notif123",
        reference = "",
        logId = "log123",
        notificationName = "campanha",
        userId = userId,
    )

    private fun sha1Hex(value: String): String =
        MessageDigest.getInstance("SHA-1").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
}
