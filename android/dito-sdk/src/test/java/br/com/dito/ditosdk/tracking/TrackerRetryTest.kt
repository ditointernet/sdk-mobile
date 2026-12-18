package br.com.dito.ditosdk.tracking

import android.content.Context
import android.provider.Settings
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import br.com.dito.ditosdk.Event
import br.com.dito.ditosdk.EventOff
import br.com.dito.ditosdk.Identify
import br.com.dito.ditosdk.IdentifyOff
import br.com.dito.ditosdk.NotificationReadOff
import br.com.dito.ditosdk.StoredCredential
import br.com.dito.ditosdk.service.ActivityMapper
import br.com.dito.ditosdk.service.MobileIngestClientInterface
import com.connectrpc.Code
import com.connectrpc.ConnectException
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.cancel
import mobileingest.v1.Api
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog
import br.com.dito.ditosdk.utils.formatToISO
import java.io.IOException
import java.util.Date
import java.util.concurrent.TimeUnit

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class TrackerRetryTest {

    private val testScope = TestScope()

    /** Scheduler separado, para poder deixar o carregamento do identify pendente. */
    private val trackerScheduler = TestCoroutineScheduler()
    private lateinit var context: Context
    private lateinit var tracker: Tracker
    private lateinit var trackerOffline: TrackerOffline
    private lateinit var trackerRetry: TrackerRetry
    private lateinit var mockClient: MobileIngestClientInterface
    private var online = true

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "device-1")
        trackerOffline = mockk(relaxed = true)
        mockClient = mockk<MobileIngestClientInterface>(relaxed = true)
        coEvery { mockClient.activity(any()) } returns Api.Response.getDefaultInstance()
        val mapper = ActivityMapper(context)
        tracker = Tracker(trackerOffline, mockClient, mapper, AnonymousState(context), scope = testScope)
        tracker.id = "user123"
        trackerRetry = TrackerRetry(
            tracker,
            trackerOffline,
            mockClient,
            mapper,
            5,
            testScope,
            isOnline = { online },
            now = { testScope.testScheduler.currentTime },
        )
        tracker.setTrackerRetry(trackerRetry)
    }

    @After
    fun tearDown() {
        testScope.cancel()
    }

    @Test
    fun `checkIdentify should update identify when API succeeds`() = testScope.runTest {
        val identifyOff = IdentifyOff(
            id = "user123",
            name = null,
            email = null,
            gender = null,
            birthday = null,
            location = null,
            customDataJson = null,
            send = false,
        )
        every { trackerOffline.getIdentify() } returns identifyOff

        trackerRetry.uploadEvents()

        advanceUntilIdle()
        verify { trackerOffline.updateIdentify("user123", true) }
    }

    @Test
    fun `checkIdentify should not update when identify is already sent`() = testScope.runTest {
        val identifyOff = IdentifyOff(
            id = "user123",
            name = null,
            email = null,
            gender = null,
            birthday = null,
            location = null,
            customDataJson = null,
            send = true,
        )
        every { trackerOffline.getIdentify() } returns identifyOff

        trackerRetry.uploadEvents()

        advanceUntilIdle()
        verify(exactly = 0) { trackerOffline.updateIdentify(any(), any()) }
    }

    @Test
    fun `checkIdentify should not mark as sent a newer identify written during its request`() = testScope.runTest {
        val requests = captureRequests("device-1")
        var stored = storedIdentify().copy(email = "antigo@x.com", send = false)
        every { trackerOffline.getIdentify() } answers { stored }
        every { trackerOffline.updateIdentify(any(), any()) } answers { stored = stored.copy(send = secondArg()) }
        coEvery { mockClient.activity(capture(requests)) } coAnswers {
            // identify(user123, email novo) gravado enquanto o reenvio do antigo está no ar.
            stored = stored.copy(email = "novo@x.com", send = false)
            Api.Response.getDefaultInstance()
        }

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        assertThat(requests.first().activitiesList.single().identify.email).isEqualTo("antigo@x.com")
        verify(exactly = 0) { trackerOffline.updateIdentify(any(), any()) }
        assertThat(stored.send).isFalse()
    }

    @Test
    fun `checkIdentify during a live identify should resend the new identify, not the old pending one`() =
        testScope.runTest {
            val requests = captureRequests("device-1")
            var stored = storedIdentify().copy(email = "antigo@x.com", send = false)
            every { trackerOffline.getIdentify() } answers { stored }
            every { trackerOffline.identify(any(), any()) } answers {
                stored = storedIdentify().copy(id = firstArg<Identify>().id, email = firstArg<Identify>().email, send = secondArg())
            }
            every { trackerOffline.updateIdentify(any(), any()) } answers { stored = stored.copy(send = secondArg()) }
            val mapper = ActivityMapper(context)
            // Tracker num scheduler próprio: o identify fica parado entre `id = U` e a gravação no disco.
            val slowTracker = Tracker(trackerOffline, mockClient, mapper, AnonymousState(context), scope = TestScope(trackerScheduler))
            val retry = TrackerRetry(slowTracker, trackerOffline, mockClient, mapper, 5, testScope)

            slowTracker.identify(Identify("user123").apply { email = "novo@x.com" }, null)
            retry.uploadEvents()
            advanceUntilIdle()
            trackerScheduler.advanceUntilIdle()
            advanceUntilIdle()

            val emails = requests.flatMap { it.activitiesList }.filter { it.hasIdentify() }.map { it.identify.email }
            assertThat(emails).contains("novo@x.com")
            assertThat(emails).doesNotContain("antigo@x.com")
        }

    @Test
    fun `checkEvent should delete event when retry limit reached`() = testScope.runTest {
        val eventOff = EventOff(1, "a1", "x", null, null, "t", 5)
        every { trackerOffline.getAllEvents() } returns listOf(eventOff)

        trackerRetry.uploadEvents()

        advanceUntilIdle()
        verify { trackerOffline.delete(1, "Event") }
    }

    @Test
    fun `checkEvent should update retry on failure`() = testScope.runTest {
        val eventOff = EventOff(1, "a1", "x", null, null, "t", 0)
        every { trackerOffline.getAllEvents() } returns listOf(eventOff)
        coEvery { mockClient.activity(any()) } throws Exception("fail")

        trackerRetry.uploadEvents()

        advanceUntilIdle()
        verify { trackerOffline.update(1, 1, "Event") }
    }

    @Test
    fun `checkEvent should delete event on success`() = testScope.runTest {
        val eventOff = EventOff(1, "a1", "x", null, null, "t", 0)
        every { trackerOffline.getAllEvents() } returns listOf(eventOff)

        trackerRetry.uploadEvents()

        advanceUntilIdle()
        verify { trackerOffline.delete(1, "Event") }
    }

    @Test
    fun `checkNotificationRead should delete notification when retry limit reached`() = testScope.runTest {
        val notificationOff = NotificationReadOff(1, "a1", "n1", "i1", 5)
        every { trackerOffline.getAllNotificationRead() } returns listOf(notificationOff)

        trackerRetry.uploadEvents()

        advanceUntilIdle()
        verify { trackerOffline.delete(1, "NotificationRead") }
    }

    @Test
    fun `checkNotificationRead should update retry on failure`() = testScope.runTest {
        val notificationOff = NotificationReadOff(1, "a1", "n1", "i1", 0)
        every { trackerOffline.getAllNotificationRead() } returns listOf(notificationOff)
        coEvery { mockClient.activity(any()) } throws Exception("fail")

        trackerRetry.uploadEvents()

        advanceUntilIdle()
        verify { trackerOffline.update(1, 1, "NotificationRead") }
    }

    @Test
    fun `checkNotificationRead should delete notification on success`() = testScope.runTest {
        val notificationOff = NotificationReadOff(1, "a1", "n1", "i1", 0)
        every { trackerOffline.getAllNotificationRead() } returns listOf(notificationOff)

        trackerRetry.uploadEvents()

        advanceUntilIdle()
        verify { trackerOffline.delete(1, "NotificationRead") }
    }

    @Test
    fun `checkEvent should drain the queue on cold start, before the identify is loaded`() = testScope.runTest {
        every { trackerOffline.getIdentify() } returns storedIdentify()
        every { trackerOffline.getAllEvents() } returns listOf(EventOff(1, "a1", "x", null, null, "t", 0))
        val coldRetry = coldStartRetry()

        coldRetry.uploadEvents()
        advanceUntilIdle()

        // O flush já correu inteiro com o `id` ainda nulo: é a ordem do cold start pelo push, e é
        // aqui que ele voltava sem drenar nada.
        verify(exactly = 0) { trackerOffline.delete(1, "Event") }

        trackerScheduler.advanceUntilIdle()
        advanceUntilIdle()
        verify { trackerOffline.delete(1, "Event") }
    }

    @Test
    fun `checkNotificationRead should drain the queue on cold start, before the identify is loaded`() =
        testScope.runTest {
            every { trackerOffline.getIdentify() } returns storedIdentify()
            every { trackerOffline.getAllNotificationRead() } returns
                listOf(NotificationReadOff(1, "a1", "n1", "", 0))
            val coldRetry = coldStartRetry()

            coldRetry.uploadEvents()
            advanceUntilIdle()

            verify(exactly = 0) { trackerOffline.delete(1, "NotificationRead") }

            trackerScheduler.advanceUntilIdle()
            advanceUntilIdle()
            verify { trackerOffline.delete(1, "NotificationRead") }
        }

    @Test
    fun `checkNotificationRead should resend the action data with the click`() = testScope.runTest {
        val notificationOff = NotificationReadOff(
            1,
            "a1",
            "n1",
            "i1",
            0,
            mapOf("action_id" to "botao_1", "action_label" to "Botão 1"),
        )
        every { trackerOffline.getAllNotificationRead() } returns listOf(notificationOff)
        val request = slot<Api.Request>()
        coEvery { mockClient.activity(capture(request)) } returns Api.Response.getDefaultInstance()

        trackerRetry.uploadEvents()

        advanceUntilIdle()
        val data = request.captured.activitiesList.first { it.hasTrackPushClick() }.trackPushClick.dataMap
        assertThat(data["action_id"]?.single?.stringValue).isEqualTo("botao_1")
        assertThat(data["action_label"]?.single?.stringValue).isEqualTo("Botão 1")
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

    /**
     * Retry apontando para um `Tracker` cujo carregamento do identify fica pendente num scheduler
     * próprio. Sem isso os dois rodariam no mesmo dispatcher e o identify carregaria primeiro — a
     * ordem oposta à do cold start, que é justamente a que se quer testar.
     */
    private fun coldStartRetry(): TrackerRetry {
        val mapper = ActivityMapper(context)
        val coldTracker = Tracker(trackerOffline, mockClient, mapper, AnonymousState(context), scope = TestScope(trackerScheduler))
        assertThat(coldTracker.idOrNull).isNull()
        return TrackerRetry(coldTracker, trackerOffline, mockClient, mapper, 5, testScope)
    }

    @Test
    fun `anonymous queued event should be sent without waiting for identify`() = testScope.runTest {
        val requests = captureRequests("device-1")
        every { trackerOffline.getAllEvents() } returns listOf(EventOff(1, "a1", "x", null, null, "t", 0, anonymous = true))
        val coldRetry = coldStartRetry()

        coldRetry.uploadEvents()
        advanceUntilIdle()

        verify { trackerOffline.delete(1, "Event") }
        val request = requests.single()
        assertThat(request.userId).isEmpty()
        assertThat(request.activitiesList.first().hasIdentify()).isTrue()
        assertThat(request.activitiesList.last().id).isEqualTo("a1")

        // Libera o identify pendente para o checkNotificationRead terminar.
        trackerScheduler.advanceUntilIdle()
        advanceUntilIdle()
    }

    @Test
    fun `anonymous queued event should stay in the queue without android id`() = testScope.runTest {
        captureRequests("")
        every { trackerOffline.getAllEvents() } returns listOf(EventOff(1, "a1", "x", null, null, "t", 0, anonymous = true))

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        coVerify(exactly = 0) { mockClient.activity(any()) }
        verify(exactly = 0) { trackerOffline.delete(1, "Event") }
        verify(exactly = 0) { trackerOffline.update(1, any(), "Event") }
    }

    @Test
    fun `queued event with owner should wait for login`() = testScope.runTest {
        captureRequests("device-1")
        every { trackerOffline.getAllEvents() } returns listOf(EventOff(1, "a1", "x", null, null, "t", 0))
        val loggedOut = Tracker(trackerOffline, mockClient, ActivityMapper(context), AnonymousState(context), scope = testScope)
        val retry = TrackerRetry(loggedOut, trackerOffline, mockClient, ActivityMapper(context), 5, testScope)

        retry.uploadEvents()
        advanceUntilIdle()

        coVerify(exactly = 0) { mockClient.activity(any()) }
        verify(exactly = 0) { trackerOffline.delete(1, "Event") }
    }

    @Test
    fun `mixed queue should go out in two requests, one per owner`() = testScope.runTest {
        val requests = captureRequests("device-1")
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "anon", "x", null, null, "t", 0, anonymous = true),
            EventOff(2, "owned", "y", null, null, "t", 0),
        )

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        assertThat(requests).hasSize(2)
        val anonymous = requests.single { it.userId.isEmpty() }
        assertThat(anonymous.activitiesList.filter { it.hasTrack() }.map { it.id }).containsExactly("anon")
        val owned = requests.single { it.userId == "user123" }
        assertThat(owned.activitiesList.map { it.id }).containsExactly("owned")
        verify { trackerOffline.delete(1, "Event") }
        verify { trackerOffline.delete(2, "Event") }
    }

    @Test
    fun `anonymous queued event should stay anonymous after login`() = testScope.runTest {
        val requests = captureRequests("device-1")
        every { trackerOffline.getAllEvents() } returns listOf(EventOff(1, "a1", "x", null, null, "t", 0, anonymous = true))

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        assertThat(tracker.idOrNull).isEqualTo("user123")
        val request = requests.single()
        assertThat(request.userId).isEmpty()
        assertThat(request.activitiesList.first().hasIdentify()).isTrue()
        verify { trackerOffline.delete(1, "Event") }
    }

    @Test
    fun `queued events of another key should go out with its client and their owner`() = testScope.runTest {
        captureRequests("device-1")
        val requestsA = mutableListOf<Api.Request>()
        val retry = otherKeyRetry(requestsA)
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "anon", "x", null, null, "t", 0, anonymous = true, credential = BRAND_A),
            EventOff(2, "owned", "y", null, null, "t", 0, userId = "seller-a", credential = BRAND_A),
        )

        retry.uploadEvents()
        advanceUntilIdle()

        coVerify(exactly = 0) { mockClient.activity(any()) }
        val anonymous = requestsA.single { it.userId.isEmpty() }.activitiesList
        assertThat(anonymous.first().hasIdentify()).isTrue()
        assertThat(anonymous.last().id).isEqualTo("anon")
        assertThat(requestsA.single { it.userId == "seller-a" }.activitiesList.map { it.id }).containsExactly("owned")
        verify { trackerOffline.delete(1, "Event") }
        verify { trackerOffline.delete(2, "Event") }
    }

    @Test
    fun `queued event of another key without owner should wait without spending a try`() = testScope.runTest {
        val requests = captureRequests("device-1")
        val requestsA = mutableListOf<Api.Request>()
        val retry = otherKeyRetry(requestsA)
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "waiting", "x", null, null, "t", 0, credential = BRAND_A),
        )

        retry.uploadEvents()
        advanceUntilIdle()

        assertThat(requestsA).isEmpty()
        assertThat(requests).isEmpty()
        verify(exactly = 0) { trackerOffline.update(1, any(), any()) }
        verify(exactly = 0) { trackerOffline.delete(1, any()) }
    }

    @Test
    fun `queued event of another key without owner should be dropped after the wait limit`() = testScope.runTest {
        val requests = captureRequests("device-1")
        val requestsA = mutableListOf<Api.Request>()
        val retry = otherKeyRetry(requestsA)
        val waitLimit = TimeUnit.DAYS.toMillis(TrackerRetry.MAX_OTHER_KEY_WAIT_DAYS)
        val old = Date(System.currentTimeMillis() - waitLimit - TimeUnit.DAYS.toMillis(1)).formatToISO()
        val recent = Date(System.currentTimeMillis() - waitLimit + TimeUnit.DAYS.toMillis(1)).formatToISO()
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "old", "x", null, null, old, 0, credential = BRAND_A),
            EventOff(2, "recent", "x", null, null, recent, 0, credential = BRAND_A),
            EventOff(3, "old-owned", "x", null, null, old, 0, userId = "seller-a", credential = BRAND_A),
            EventOff(4, "old-active", "x", null, null, old, 0, userId = "user123"),
            EventOff(5, "bad-ts", "x", null, null, "t", 0, credential = BRAND_A),
            EventOff(6, "old-anon", "x", null, null, old, 0, anonymous = true, credential = BRAND_A),
        )

        retry.uploadEvents()
        advanceUntilIdle()

        verify { trackerOffline.delete(1, "Event") }
        verify(exactly = 0) { trackerOffline.delete(2, any()) }
        verify(exactly = 0) { trackerOffline.update(2, any(), any()) }
        verify(exactly = 0) { trackerOffline.delete(5, any()) }
        assertThat(requestsA.single { it.userId == "seller-a" }.activitiesList.map { it.id }).containsExactly("old-owned")
        assertThat(requestsA.single { it.userId.isEmpty() }.activitiesList.last().id).isEqualTo("old-anon")
        assertThat(requests.single().activitiesList.map { it.id }).containsExactly("old-active")
    }

    @Test
    fun `queued event of another key without owner should count the wait from when it was queued`() = testScope.runTest {
        captureRequests("device-1")
        val retry = otherKeyRetry(mutableListOf())
        val waitLimit = TimeUnit.DAYS.toMillis(TrackerRetry.MAX_OTHER_KEY_WAIT_DAYS)
        val oldMillis = System.currentTimeMillis() - waitLimit - TimeUnit.DAYS.toMillis(1)
        val old = Date(oldMillis).formatToISO()
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "old-event-just-queued", "x", null, null, old, 0, credential = BRAND_A, queuedAt = System.currentTimeMillis()),
            EventOff(2, "queued-long-ago", "x", null, null, old, 0, credential = BRAND_A, queuedAt = oldMillis),
        )

        retry.uploadEvents()
        advanceUntilIdle()

        verify(exactly = 0) { trackerOffline.delete(1, any()) }
        verify { trackerOffline.delete(2, "Event") }
    }

    @Test
    fun `queued event without owner should go out with the current user when its key is active again`() =
        testScope.runTest {
            val requests = captureRequests("device-1")
            val mapper = ActivityMapper(context)
            val trackerA = Tracker(
                trackerOffline, mockClient, mapper, AnonymousState(context), scope = testScope, activeCredential = BRAND_A,
            )
            trackerA.id = "user123"
            val retry = TrackerRetry(trackerA, trackerOffline, mockClient, mapper, 5, testScope)
            every { trackerOffline.getAllEvents() } returns listOf(
                EventOff(1, "waiting", "x", null, null, "t", 0, credential = BRAND_A),
            )

            retry.uploadEvents()
            advanceUntilIdle()

            assertThat(requests.single { it.userId == "user123" }.activitiesList.map { it.id }).containsExactly("waiting")
            verify { trackerOffline.delete(1, "Event") }
        }

    @Test
    fun `queued event of another key should not carry the pending identify of the active key`() = testScope.runTest {
        captureRequests("device-1")
        pendingIdentify()
        coEvery { mockClient.activity(any()) } throws IOException("fora do ar")
        val requestsA = mutableListOf<Api.Request>()
        val retry = otherKeyRetry(requestsA)
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "owned", "x", null, null, "t", 0, userId = "user123", credential = BRAND_A),
        )

        retry.uploadEvents()
        advanceUntilIdle()

        val activities = requestsA.single().activitiesList
        assertThat(activities.none { it.hasIdentify() }).isTrue()
        assertThat(activities.map { it.id }).containsExactly("owned")
        verify(exactly = 0) { trackerOffline.updateIdentify(any(), any()) }
    }

    @Test
    fun `queued click of another key should go out with its client`() = testScope.runTest {
        captureRequests("device-1")
        val requestsA = mutableListOf<Api.Request>()
        val retry = otherKeyRetry(requestsA)
        every { trackerOffline.getAllNotificationRead() } returns listOf(
            NotificationReadOff(1, "click", "notif1", "seller-a", 0, credential = BRAND_A),
        )

        retry.uploadEvents()
        advanceUntilIdle()

        coVerify(exactly = 0) { mockClient.activity(any()) }
        assertThat(requestsA.single().userId).isEqualTo("seller-a")
        verify { trackerOffline.delete(1, "NotificationRead") }
    }

    @Test
    fun `queued rows of another legacy key should wait without spending a try`() = testScope.runTest {
        val requests = captureRequests("device-1")
        val retry = TrackerRetry(tracker, trackerOffline, mockClient, ActivityMapper(context), 5, testScope) {
            error("credencial legada não monta cliente do disco")
        }
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "anon", "x", null, null, "t", 0, anonymous = true, credential = LEGACY_A),
            EventOff(2, "owned", "y", null, null, "t", 0, userId = "seller-a", credential = LEGACY_A),
        )
        every { trackerOffline.getAllNotificationRead() } returns listOf(
            NotificationReadOff(3, "click", "notif1", "seller-a", 0, credential = LEGACY_A),
        )

        retry.uploadEvents()
        advanceUntilIdle()

        assertThat(requests).isEmpty()
        verify(exactly = 0) { trackerOffline.update(any(), any(), any()) }
        verify(exactly = 0) { trackerOffline.delete(any(), any()) }
    }

    @Test
    fun `queued rows of another legacy key should be dropped after the wait limit`() = testScope.runTest {
        captureRequests("device-1")
        val retry = TrackerRetry(tracker, trackerOffline, mockClient, ActivityMapper(context), 5, testScope) {
            error("credencial legada não monta cliente do disco")
        }
        val waitLimit = TimeUnit.DAYS.toMillis(TrackerRetry.MAX_OTHER_KEY_WAIT_DAYS)
        val old = Date(System.currentTimeMillis() - waitLimit - TimeUnit.DAYS.toMillis(1)).formatToISO()
        val recent = Date(System.currentTimeMillis() - waitLimit + TimeUnit.DAYS.toMillis(1)).formatToISO()
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "old-owned", "x", null, null, old, 0, userId = "seller-a", credential = LEGACY_A),
            EventOff(2, "recent-owned", "x", null, null, recent, 0, userId = "seller-a", credential = LEGACY_A),
            EventOff(3, "old-anon", "x", null, null, old, 0, anonymous = true, credential = LEGACY_A),
        )
        every { trackerOffline.getAllNotificationRead() } returns listOf(
            NotificationReadOff(4, "old-click", "n1", "seller-a", 0, timestamp = old, credential = LEGACY_A),
            NotificationReadOff(5, "recent-click", "n2", "seller-a", 0, timestamp = recent, credential = LEGACY_A),
        )

        retry.uploadEvents()
        advanceUntilIdle()

        verify { trackerOffline.delete(1, "Event") }
        verify { trackerOffline.delete(3, "Event") }
        verify { trackerOffline.delete(4, "NotificationRead") }
        verify(exactly = 0) { trackerOffline.delete(2, any()) }
        verify(exactly = 0) { trackerOffline.delete(5, any()) }
    }

    @Test
    fun `queued rows of a legacy key should go out when its key is active again`() = testScope.runTest {
        val requests = captureRequests("device-1")
        val mapper = ActivityMapper(context)
        val trackerA = Tracker(
            trackerOffline, mockClient, mapper, AnonymousState(context), scope = testScope, activeCredential = LEGACY_A,
        )
        trackerA.id = "seller-a"
        val retry = TrackerRetry(trackerA, trackerOffline, mockClient, mapper, 5, testScope) {
            error("a chave da linha é a ativa")
        }
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "owned", "x", null, null, "t", 0, userId = "seller-a", credential = LEGACY_A),
        )
        every { trackerOffline.getAllNotificationRead() } returns listOf(
            NotificationReadOff(2, "click", "notif1", "seller-a", 0, credential = LEGACY_A),
        )

        retry.uploadEvents()
        advanceUntilIdle()

        assertThat(requests.flatMap { it.activitiesList }.map { it.id }).containsAtLeast("owned", "click")
        verify { trackerOffline.delete(1, "Event") }
        verify { trackerOffline.delete(2, "NotificationRead") }
    }

    @Test
    fun `pending identify of another key should not go out with the active client`() = testScope.runTest {
        val requests = captureRequests("device-1")
        every { trackerOffline.getIdentify() } returns storedIdentify().copy(send = false, credential = BRAND_A)
        every { trackerOffline.getAllEvents() } returns listOf(EventOff(1, "active", "x", null, null, "t", 0))

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        assertThat(requests.flatMap { it.activitiesList }.none { it.hasIdentify() }).isTrue()
        assertThat(requests.single { it.userId == "user123" }.activitiesList.map { it.id }).containsExactly("active")
        verify(exactly = 0) { trackerOffline.updateIdentify(any(), any()) }
    }

    @Test
    fun `pending identify should go out before the waiting rows when its key is active again`() = testScope.runTest {
        val requests = captureRequests("device-1")
        val mapper = ActivityMapper(context)
        val trackerA = Tracker(
            trackerOffline, mockClient, mapper, AnonymousState(context), scope = testScope, activeCredential = BRAND_A,
        )
        trackerA.id = "user123"
        val retry = TrackerRetry(trackerA, trackerOffline, mockClient, mapper, 5, testScope)
        var stored = storedIdentify().copy(send = false, credential = BRAND_A)
        every { trackerOffline.getIdentify() } answers { stored }
        every { trackerOffline.updateIdentify(any(), any()) } answers { stored = stored.copy(send = secondArg()) }
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "waiting", "x", null, null, "t", 0, credential = BRAND_A),
        )

        retry.uploadEvents()
        advanceUntilIdle()

        val activities = requests.flatMap { it.activitiesList }
        assertThat(activities.indexOfFirst { it.hasIdentify() }).isEqualTo(0)
        assertThat(activities.indexOfFirst { it.id == "waiting" }).isGreaterThan(0)
        assertThat(stored.send).isTrue()
        verify { trackerOffline.delete(1, "Event") }
    }

    private class OtherBrandSetup(val tracker: Tracker, val retry: TrackerRetry, val offline: TrackerOffline)

    /** Tracker de B montado com o identify de seller-a, gravado com a chave de A, no disco. */
    private fun brandBWithIdentifyOfA(send: Boolean): OtherBrandSetup {
        val offline = TrackerOffline(context, useInMemoryDatabase = true, allowMainThreadQueries = true)
        offline.identify(Identify("seller-a"), send = send, credential = BRAND_A)
        val mapper = ActivityMapper(context)
        val trackerB = Tracker(offline, mockClient, mapper, AnonymousState(context), scope = testScope, activeCredential = BRAND_B)
        val retry = TrackerRetry(trackerB, offline, mockClient, mapper, 5, testScope)
        trackerB.setTrackerRetry(retry)
        return OtherBrandSetup(trackerB, retry, offline)
    }

    @Test
    fun `event under another key before its identify should not go out as the user of the stored identify`() =
        testScope.runTest {
            val requests = captureRequests("device-1")
            val setup = brandBWithIdentifyOfA(send = false)

            setup.tracker.event(Event("venda-b"))
            advanceUntilIdle()

            val sent = requests.single { r -> r.activitiesList.any { it.hasTrack() } }
            assertThat(sent.userId).isEmpty()
            assertThat(requests.none { it.userId == "seller-a" }).isTrue()
            assertThat(setup.tracker.idOrNull).isNull()
            val stored = setup.offline.getIdentify()!!
            assertThat(stored.id).isEqualTo("seller-a")
            assertThat(stored.send).isFalse()
            assertThat(stored.credential).isEqualTo(BRAND_A)
        }

    @Test
    fun `token should not go out under another key for the user of the stored identify`() = testScope.runTest {
        val requests = captureRequests("device-1")
        AnonymousState(context).lastToken = "token123"
        val setup = brandBWithIdentifyOfA(send = true)

        setup.retry.uploadEvents()
        advanceUntilIdle()

        assertThat(requests.none { r -> r.activitiesList.any { it.hasTokenRegister() } }).isTrue()
        assertThat(setup.tracker.idOrNull).isNull()
    }

    @Test
    fun `token should not be resent for the current user when the sent identify on disk is of another key`() =
        testScope.runTest {
            val requests = captureRequests("device-1")
            AnonymousState(context).lastToken = "token123"
            val setup = brandBWithIdentifyOfA(send = true)
            advanceUntilIdle()
            setup.tracker.id = "seller-a"

            setup.retry.uploadEvents()
            advanceUntilIdle()

            assertThat(requests.none { r -> r.activitiesList.any { it.hasTokenRegister() } }).isTrue()
        }

    @Test
    fun `manifest tracker with the same key as the stored identify should keep its user and resend the token`() =
        testScope.runTest {
            val requests = captureRequests("device-1")
            AnonymousState(context).lastToken = "token123"
            val offline = TrackerOffline(context, useInMemoryDatabase = true, allowMainThreadQueries = true)
            offline.identify(Identify("seller-a"), send = true, credential = BRAND_A)
            offline.event(Event("venda-a"), "venda-a", "t", userId = "seller-a", credential = BRAND_A)
            val mapper = ActivityMapper(context)
            val manifestTracker = Tracker(
                offline, mockClient, mapper, AnonymousState(context), scope = testScope, activeCredential = BRAND_A,
            )
            val otherKeyClient = mockk<MobileIngestClientInterface>(relaxed = true)
            val retry = TrackerRetry(manifestTracker, offline, mockClient, mapper, 5, testScope, clientFor = { otherKeyClient })
            manifestTracker.setTrackerRetry(retry)
            advanceUntilIdle()

            retry.uploadEvents()
            advanceUntilIdle()

            assertThat(manifestTracker.idOrNull).isEqualTo("seller-a")
            val sellerRequests = requests.filter { it.userId == "seller-a" }
            assertThat(sellerRequests.flatMap { it.activitiesList }.map { it.id }).contains("venda-a")
            assertThat(sellerRequests.flatMap { it.activitiesList }.any { it.hasTokenRegister() }).isTrue()
            assertThat(offline.getAllEvents().orEmpty()).isEmpty()
            coVerify(exactly = 0) { otherKeyClient.activity(any()) }
        }

    @Test
    fun `queued event of the active key without owner should not go out as the user of another key`() =
        testScope.runTest {
            val requests = captureRequests("device-1")
            val setup = brandBWithIdentifyOfA(send = true)
            setup.offline.event(Event("sem-dono"), "sem-dono", "t", credential = BRAND_B)

            setup.retry.uploadEvents()
            advanceUntilIdle()

            assertThat(requests).isEmpty()
            assertThat(setup.offline.getAllEvents()!!.single().retry).isEqualTo(0)
        }

    private class ManifestSetup(
        val tracker: Tracker,
        val retry: TrackerRetry,
        val offline: TrackerOffline,
        val otherKeyCalls: List<StoredCredential>,
    )

    /** Tracker como o `Dito.init(context, options)` monta com a chave de A no manifest. */
    private fun manifestTrackerOfA(
        offline: TrackerOffline = TrackerOffline(context, useInMemoryDatabase = true, allowMainThreadQueries = true),
    ): ManifestSetup {
        val mapper = ActivityMapper(context)
        val tracker = Tracker(offline, mockClient, mapper, AnonymousState(context), scope = testScope, activeCredential = BRAND_A)
        val otherKeyCalls = mutableListOf<StoredCredential>()
        val otherKeyClient = mockk<MobileIngestClientInterface>(relaxed = true)
        val retry = TrackerRetry(
            tracker,
            offline,
            mockClient,
            mapper,
            5,
            testScope,
            isOnline = { online },
            now = { testScope.testScheduler.currentTime },
        ) {
            otherKeyCalls += it
            otherKeyClient
        }
        tracker.setTrackerRetry(retry)
        return ManifestSetup(tracker, retry, offline, otherKeyCalls)
    }

    @Test
    fun `manifest tracker should load the pending identify of its key and send it with the active client`() =
        testScope.runTest {
            val requests = captureRequests("device-1")
            val offline = TrackerOffline(context, useInMemoryDatabase = true, allowMainThreadQueries = true)
            offline.identify(Identify("seller-a"), send = false, credential = BRAND_A)
            val setup = manifestTrackerOfA(offline)
            advanceUntilIdle()

            setup.retry.uploadEvents()
            advanceUntilIdle()

            assertThat(setup.tracker.idOrNull).isEqualTo("seller-a")
            val identify = requests.single { r -> r.activitiesList.any { it.hasIdentify() } }
            assertThat(identify.userId).isEqualTo("seller-a")
            assertThat(offline.getIdentify()!!.send).isTrue()
            assertThat(setup.otherKeyCalls).isEmpty()
        }

    @Test
    fun `click under the manifest tracker should be queued with the manifest key and go out with the active client`() =
        testScope.runTest {
            val requests = captureRequests("device-1")
            online = false
            coEvery { mockClient.activity(any()) } coAnswers {
                if (!online) throw IOException("fora do ar")
                requests += firstArg<Api.Request>()
                Api.Response.getDefaultInstance()
            }
            val setup = manifestTrackerOfA()

            setup.tracker.notificationClick("notif1", "ref", "seller-a")
            advanceUntilIdle()

            assertThat(setup.offline.getAllNotificationRead()!!.single().credential).isEqualTo(BRAND_A)

            online = true
            setup.retry.uploadEvents()
            advanceUntilIdle()

            assertThat(requests.single().userId).isEqualTo("seller-a")
            assertThat(requests.single().activitiesList.single().hasTrackPushClick()).isTrue()
            assertThat(setup.offline.getAllNotificationRead().orEmpty()).isEmpty()
            assertThat(setup.otherKeyCalls).isEmpty()
        }

    @Test
    fun `queued rows without user of the manifest key should go out with the active client`() = testScope.runTest {
        val requests = captureRequests("device-1")
        val setup = manifestTrackerOfA()
        setup.offline.event(Event("anonimo"), "anonimo", "t", anonymous = true, credential = BRAND_A)
        setup.offline.event(Event("sem-dono"), "sem-dono", "t", credential = BRAND_A)
        advanceUntilIdle()
        setup.tracker.id = "seller-a"

        setup.retry.uploadEvents()
        advanceUntilIdle()

        val anonymous = requests.single { it.userId.isEmpty() }.activitiesList
        assertThat(anonymous.first().hasIdentify()).isTrue()
        assertThat(anonymous.last().id).isEqualTo("anonimo")
        assertThat(requests.single { it.userId == "seller-a" }.activitiesList.map { it.id }).containsExactly("sem-dono")
        assertThat(setup.offline.getAllEvents().orEmpty()).isEmpty()
        assertThat(setup.otherKeyCalls).isEmpty()
    }

    @Test
    fun `queued row without user of another key should wait under the manifest tracker`() = testScope.runTest {
        val requests = captureRequests("device-1")
        val setup = manifestTrackerOfA()
        setup.offline.event(Event("sem-dono-b"), "sem-dono-b", "t", credential = BRAND_B)
        advanceUntilIdle()
        setup.tracker.id = "seller-a"

        setup.retry.uploadEvents()
        advanceUntilIdle()

        assertThat(requests).isEmpty()
        assertThat(setup.otherKeyCalls).isEmpty()
        val waiting = setup.offline.getAllEvents()!!.single()
        assertThat(waiting.activityId).isEqualTo("sem-dono-b")
        assertThat(waiting.retry).isEqualTo(0)
    }

    private fun otherKeyRetry(requestsA: MutableList<Api.Request>): TrackerRetry {
        val clientA = mockk<MobileIngestClientInterface>()
        coEvery { clientA.activity(capture(requestsA)) } returns Api.Response.getDefaultInstance()
        return TrackerRetry(tracker, trackerOffline, mockClient, ActivityMapper(context), 5, testScope) {
            assertThat(it).isEqualTo(BRAND_A)
            clientA
        }
    }

    @Test
    fun `concurrent uploads should send the queued batch once`() = testScope.runTest {
        val requests = captureRequests("device-1")
        var queue = listOf(EventOff(1, "a1", "x", null, null, "t", 0, anonymous = true))
        every { trackerOffline.getAllEvents() } answers { queue.takeIf { it.isNotEmpty() } }
        every { trackerOffline.delete(any(), "Event") } answers {
            val id = firstArg<Int>()
            queue = queue.filter { it.id != id }
        }
        coEvery { mockClient.activity(capture(requests)) } coAnswers {
            delay(100)
            Api.Response.getDefaultInstance()
        }

        trackerRetry.uploadEvents()
        trackerRetry.uploadEvents()
        advanceUntilIdle()

        assertThat(requests).hasSize(1)
    }

    @Test
    fun `checkIdentify success should register the last token again`() = testScope.runTest {
        val requests = captureRequests("device-1")
        AnonymousState(context).lastToken = "token123"
        pendingIdentify()

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        val resent = requests.single { r -> r.activitiesList.any { it.hasTokenRegister() } }
        assertThat(resent.userId).isEqualTo("user123")
        assertThat(resent.activitiesList.single().tokenRegister.token).isEqualTo("token123")
    }

    @Test
    fun `checkIdentify should not resend the token when the user changed`() = testScope.runTest {
        val requests = captureRequests("device-1")
        AnonymousState(context).lastToken = "token123"
        every { trackerOffline.getIdentify() } returns storedIdentify().copy(send = false)
        tracker.id = "other-user"

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        verify { trackerOffline.updateIdentify("user123", true) }
        assertThat(requests.none { r -> r.activitiesList.any { it.hasTokenRegister() } }).isTrue()
    }

    private class TokenSetup(
        val tracker: Tracker,
        val retry: TrackerRetry,
        val offline: TrackerOffline,
        val requests: MutableList<Api.Request>,
    )

    private fun tokenSetup(registerLatency: Long = 0, identifyLatency: Long = 0, pingLatency: Long = 0): TokenSetup {
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "device-1")
        val offline = TrackerOffline(context, useInMemoryDatabase = true, allowMainThreadQueries = true)
        val requests = mutableListOf<Api.Request>()
        coEvery { mockClient.activity(any()) } coAnswers {
            val request = firstArg<Api.Request>()
            if (request.activitiesList.any { it.hasTokenRegister() }) delay(registerLatency)
            if (request.activitiesList.any { it.hasIdentify() }) delay(identifyLatency)
            if (request.activitiesList.any { it.hasTokenPing() }) delay(pingLatency)
            if (!online) throw ConnectException(Code.UNAVAILABLE, "offline")
            requests += request
            Api.Response.getDefaultInstance()
        }
        val mapper = ActivityMapper(context)
        val tokenTracker = Tracker(offline, mockClient, mapper, AnonymousState(context), scope = testScope)
        offline.identify(Identify("user123"), send = true)
        tokenTracker.id = "user123"
        val retry = TrackerRetry(
            tokenTracker,
            offline,
            mockClient,
            mapper,
            5,
            testScope,
            isOnline = { online },
            now = { testScope.testScheduler.currentTime },
        )
        return TokenSetup(tokenTracker, retry, offline, requests)
    }

    @Test
    fun `token register that failed after identify should go out when the network returns`() = testScope.runTest {
        val setup = tokenSetup()
        online = false
        setup.tracker.registerToken("token123")
        advanceUntilIdle()

        online = true
        setup.retry.uploadEvents()
        advanceUntilIdle()
        setup.retry.uploadEvents()
        advanceUntilIdle()

        val sent = setup.requests.single()
        assertThat(sent.userId).isEqualTo("user123")
        assertThat(sent.activitiesList.single().tokenRegister.token).isEqualTo("token123")
    }

    @Test
    fun `token should not go out before the identify of the user is accepted`() = testScope.runTest {
        val setup = tokenSetup(identifyLatency = 100)
        setup.offline.identify(Identify("user123"), send = false)
        online = false
        setup.tracker.registerToken("token123")
        advanceUntilIdle()

        online = true
        setup.retry.uploadEvents()
        advanceUntilIdle()

        val activities = setup.requests.flatMap { it.activitiesList }
        assertThat(activities.indexOfFirst { it.hasIdentify() }).isLessThan(activities.indexOfFirst { it.hasTokenRegister() })
    }

    @Test
    fun `failed token resend should arm the backoff and go out at its end`() = testScope.runTest {
        val setup = tokenSetup()
        online = false
        setup.tracker.registerToken("token123")
        advanceUntilIdle()
        setup.retry.uploadEvents()
        advanceUntilIdle()

        online = true
        setup.retry.uploadEvents()
        advanceTimeBy(1_000)
        assertThat(setup.requests).isEmpty()

        advanceTimeBy(60_000)
        assertThat(setup.requests.single().activitiesList.single().tokenRegister.token).isEqualTo("token123")
    }

    @Test
    fun `token register and its retry at the same time should send a single register`() = testScope.runTest {
        val setup = tokenSetup(registerLatency = 100)
        online = false
        setup.tracker.registerToken("token123")
        advanceUntilIdle()

        online = true
        setup.tracker.registerToken("token123")
        setup.retry.uploadEvents()
        advanceUntilIdle()

        val activities = setup.requests.map { it.activitiesList.single() }
        assertThat(activities.map { it.hasTokenRegister() to it.hasTokenPing() }).containsExactly(true to false)
        assertThat(activities.single().tokenRegister.token).isEqualTo("token123")
    }

    @Test
    fun `token register always refused should respect the queue backoff and go out once accepted`() = testScope.runTest {
        val setup = tokenSetup()
        setup.tracker.setTrackerRetry(setup.retry)
        var accepting = false
        var refused = 0
        coEvery { mockClient.activity(any()) } coAnswers {
            val request = firstArg<Api.Request>()
            if (!accepting && request.activitiesList.any { it.hasTokenRegister() }) {
                refused++
                throw ConnectException(Code.UNAVAILABLE, "recusado")
            }
            setup.requests += request
            Api.Response.getDefaultInstance()
        }

        setup.tracker.registerToken("T1")
        runCurrent()
        val refusedLive = refused
        repeat(10) {
            setup.retry.uploadEvents()
            advanceTimeBy(1_000)
        }
        val refusedInBackoff = refused
        advanceTimeBy(TrackerRetry.BACKOFF_MS)
        val refusedAfterBackoff = refused
        accepting = true
        setup.retry.uploadEvents()
        advanceUntilIdle()

        assertThat(refusedLive).isEqualTo(2)
        assertThat(refusedInBackoff).isEqualTo(2)
        assertThat(refusedAfterBackoff).isEqualTo(3)
        assertThat(tokenActivities(setup.requests)).containsExactly("register:T1")
    }

    @Test
    fun `token refused right after the pending identify should be tried once per pass`() = testScope.runTest {
        val setup = tokenSetup()
        AnonymousState(context).lastToken = "T1"
        setup.offline.identify(Identify("user123"), send = false)
        var refused = 0
        coEvery { mockClient.activity(any()) } coAnswers {
            val request = firstArg<Api.Request>()
            if (request.activitiesList.any { it.hasTokenRegister() }) {
                refused++
                throw ConnectException(Code.UNAVAILABLE, "recusado")
            }
            setup.requests += request
            Api.Response.getDefaultInstance()
        }

        setup.retry.uploadEvents()
        runCurrent()
        val refusedInPass = refused
        setup.retry.uploadEvents()
        advanceTimeBy(1_000)

        assertThat(setup.requests.flatMap { it.activitiesList }.count { it.hasIdentify() }).isEqualTo(1)
        assertThat(refusedInPass).isEqualTo(1)
        assertThat(refused).isEqualTo(1)
    }

    private fun tokenActivities(requests: List<Api.Request>): List<String> =
        requests.flatMap { it.activitiesList }.mapNotNull {
            when {
                it.hasTokenRegister() -> "register:${it.tokenRegister.token}"
                it.hasTokenPing() -> "ping:${it.tokenPing.token}"
                else -> null
            }
        }

    /** Ping de T1 no ar (100 ms), levando o identify pendente do usuário no mesmo request. */
    private fun TestScope.pingWithPendingIdentify(results: MutableList<Tracker.OperationStatus?>): TokenSetup {
        val setup = tokenSetup(pingLatency = 100)
        setup.tracker.registerToken("T1")
        advanceUntilIdle()
        // Confirmação vencida: só assim o mesmo token sai de novo, como ping.
        AnonymousState(context).let { it.setConfirmed(it.confirmedUserId, it.confirmedToken, at = 1L) }
        setup.offline.identify(Identify("user123"), send = false)
        setup.tracker.registerToken("T1") { status, _ -> results += status }
        advanceTimeBy(10)
        return setup
    }

    @Test
    fun `token rotated during a ping that took the pending identify should go out as register`() = testScope.runTest {
        val results = mutableListOf<Tracker.OperationStatus?>()
        val setup = pingWithPendingIdentify(results)

        setup.tracker.registerToken("T2") { status, _ -> results += status }
        advanceUntilIdle()

        assertThat(results).containsExactly(Tracker.OperationStatus.SENT, Tracker.OperationStatus.SENT)
        assertThat(tokenActivities(setup.requests)).containsExactly("register:T1", "ping:T1", "register:T2").inOrder()
    }

    @Test
    fun `logout and identify during a ping that took the pending identify should register the token again`() =
        testScope.runTest {
            val results = mutableListOf<Tracker.OperationStatus?>()
            val setup = pingWithPendingIdentify(results)

            setup.tracker.logout()
            setup.tracker.identify(Identify("user123")) { status, _ -> results += status }
            advanceUntilIdle()

            assertThat(results).containsExactly(Tracker.OperationStatus.SENT, Tracker.OperationStatus.SENT)
            assertThat(tokenActivities(setup.requests)).containsExactly("register:T1", "ping:T1", "register:T1").inOrder()
        }

    @Test
    fun `queue should keep draining after a token rotated during a ping that took the pending identify`() =
        testScope.runTest {
            val setup = pingWithPendingIdentify(mutableListOf())
            setup.tracker.registerToken("T2")
            advanceUntilIdle()
            setup.retry.uploadEvents()
            advanceUntilIdle()

            setup.offline.event(Event("depois-do-token"), "act-1", "2026-12-03T10:00:00.000Z", userId = "user123")
            setup.retry.uploadEvents()
            advanceUntilIdle()

            assertThat(setup.requests.flatMap { it.activitiesList }.filter { it.hasTrack() }.map { it.id }).containsExactly("act-1")
            assertThat(setup.offline.getAllEvents().orEmpty()).isEmpty()
        }

    @Test
    fun `checkNotificationRead should resend log id and name with the click`() = testScope.runTest {
        val requests = captureRequests("device-1")
        every { trackerOffline.getAllNotificationRead() } returns
            listOf(NotificationReadOff(1, "a1", "n1", "i1", 0, logId = "log1", notificationName = "Campanha"))

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        val info = requests.single().activitiesList.single().trackPushClick.notification
        assertThat(info.dispatchId).isEqualTo("log1")
        assertThat(info.name).isEqualTo("Campanha")
        assertThat(info.channel).isEqualTo("mobile")
    }

    @Test
    fun `queued delivery should be resent as a push receipt`() = testScope.runTest {
        val requests = captureRequests("device-1")
        every { trackerOffline.getAllEvents() } returns listOf(receiveOff(anonymous = false))

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        val request = requests.single()
        assertThat(request.userId).isEqualTo("user123")
        assertThat(request.activitiesList.first().hasIdentify()).isTrue()
        val activity = request.activitiesList.single { it.hasTrackPushReceipt() }
        assertThat(activity.id).isEqualTo("a1")
        assertThat(activity.hasTrack()).isFalse()
        val info = activity.trackPushReceipt.notification
        assertThat(info.notificationId).isEqualTo("n1")
        assertThat(info.dispatchId).isEqualTo("log1")
        assertThat(info.name).isEqualTo("Campanha")
        assertThat(info.identifier).isEqualTo("user123")
        assertThat(info.channel).isEqualTo("mobile")
        verify { trackerOffline.delete(1, "Event") }
    }

    @Test
    fun `anonymous queued delivery should be resent as a push receipt of the device user`() = testScope.runTest {
        val requests = captureRequests("device-1")
        every { trackerOffline.getAllEvents() } returns listOf(receiveOff(anonymous = true))

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        val request = requests.single()
        assertThat(request.userId).isEmpty()
        val info = request.activitiesList.single { it.hasTrackPushReceipt() }.trackPushReceipt.notification
        assertThat(info.notificationId).isEqualTo("n1")
        assertThat(info.identifier).isEqualTo(sha1Hex("device-1"))
    }

    private fun receiveOff(anonymous: Boolean) = EventOff(
        1,
        "a1",
        "receive-android-notification",
        null,
        """{"dispatch_id":"log1","notification_id":"n1","notification_name":"Campanha"}""",
        "t",
        0,
        anonymous,
    )

    private fun sha1Hex(value: String): String =
        java.security.MessageDigest.getInstance("SHA-1").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    @Test
    fun `retry without android id should send nothing nor spend attempts, and send all when it comes back`() =
        testScope.runTest {
            val requests = captureRequests("")
            every { trackerOffline.getIdentify() } returns storedIdentify().copy(send = false)
            every { trackerOffline.getAllEvents() } returns listOf(
                EventOff(1, "anon", "x", null, null, "t", 0, anonymous = true),
                EventOff(2, "owned", "y", null, null, "t", 0),
                EventOff(3, "old", "z", null, null, "t", 5),
            )
            every { trackerOffline.getAllNotificationRead() } returns listOf(NotificationReadOff(4, "a4", "n1", "i1", 0))

            trackerRetry.uploadEvents()
            advanceUntilIdle()

            coVerify(exactly = 0) { mockClient.activity(any()) }
            verify(exactly = 0) { trackerOffline.update(any(), any(), any()) }
            // Só o que já esgotou as tentativas sai da fila.
            verify(exactly = 1) { trackerOffline.delete(any(), any()) }
            verify { trackerOffline.delete(3, "Event") }
            verify(exactly = 0) { trackerOffline.updateIdentify(any(), any()) }

            Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "device-1")
            trackerRetry.uploadEvents()
            advanceUntilIdle()

            assertThat(requests.all { it.device.deviceId == "device-1" }).isTrue()
            verify { trackerOffline.updateIdentify("user123", true) }
            verify { trackerOffline.delete(1, "Event") }
            verify { trackerOffline.delete(2, "Event") }
            verify { trackerOffline.delete(3, "Event") }
            verify { trackerOffline.delete(4, "NotificationRead") }
        }

    @Test
    fun `concurrent passes should not send identify nor click twice`() = testScope.runTest {
        val requests = captureRequests("device-1")
        var identify: IdentifyOff? = storedIdentify().copy(send = false)
        every { trackerOffline.getIdentify() } answers { identify }
        every { trackerOffline.updateIdentify("user123", true) } answers { identify = identify?.copy(send = true) }
        var clicks: List<NotificationReadOff>? = listOf(NotificationReadOff(1, "c1", "n1", "i1", 0))
        every { trackerOffline.getAllNotificationRead() } answers { clicks }
        every { trackerOffline.delete(1, "NotificationRead") } answers { clicks = null }
        coEvery { mockClient.activity(capture(requests)) } coAnswers {
            delay(100)
            Api.Response.getDefaultInstance()
        }

        trackerRetry.uploadEvents()
        trackerRetry.uploadEvents()
        trackerRetry.uploadEvents()
        advanceUntilIdle()

        assertThat(requests.count { r -> r.activitiesList.any { it.hasIdentify() } }).isEqualTo(1)
        assertThat(requests.count { r -> r.activitiesList.any { it.hasTrackPushClick() } }).isEqualTo(1)
    }

    @Test
    fun `pass after a failed pass should wait the backoff and run once at its end`() = testScope.runTest {
        val requests = failingEventQueue()

        trackerRetry.uploadEvents()
        advanceTimeBy(10_000)
        trackerRetry.uploadEvents()
        trackerRetry.uploadEvents()
        advanceTimeBy(49_000)
        assertThat(requests).hasSize(1)

        advanceTimeBy(1_001)
        assertThat(requests).hasSize(2)
        verify { trackerOffline.update(1, 2, "Event") }
    }

    @Test
    fun `failure of another key rows should not arm the backoff of the active key queue`() = testScope.runTest {
        captureRequests("device-1")
        val attemptsA = mutableListOf<Api.Request>()
        val clientA = mockk<MobileIngestClientInterface>()
        coEvery { clientA.activity(capture(attemptsA)) } throws IOException("marca A fora do ar")
        val retry = TrackerRetry(
            tracker, trackerOffline, mockClient, ActivityMapper(context), 5, testScope,
            isOnline = { online },
            now = { testScope.testScheduler.currentTime },
            clientFor = { clientA },
        )
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "owned-a", "x", null, null, "t", 0, userId = "seller-a", credential = BRAND_A),
        )
        every { trackerOffline.getAllNotificationRead() } returns listOf(
            NotificationReadOff(2, "click-a", "n1", "seller-a", 0, credential = BRAND_A),
        )

        retry.uploadEvents()
        advanceTimeBy(1_000)
        retry.uploadEvents()
        advanceTimeBy(1_000)

        assertThat(attemptsA.count { r -> r.activitiesList.any { it.id == "owned-a" } }).isEqualTo(2)
        assertThat(attemptsA.count { r -> r.activitiesList.any { it.id == "click-a" } }).isEqualTo(2)
        verify { trackerOffline.update(1, 1, "Event") }
        verify { trackerOffline.update(2, 1, "NotificationRead") }
    }

    @Test
    fun `scheduled pass should not run without network nor spend attempts`() = testScope.runTest {
        val requests = failingEventQueue()
        trackerRetry.uploadEvents()
        advanceUntilIdle()
        online = false

        trackerRetry.uploadEvents()
        advanceTimeBy(120_000)

        assertThat(requests).hasSize(1)
        verify(exactly = 0) { trackerOffline.update(1, 2, "Event") }
    }

    @Test
    fun `reconnection pass should ignore the backoff and cancel the scheduled pass`() = testScope.runTest {
        val requests = failingEventQueue()
        trackerRetry.uploadEvents()
        advanceTimeBy(1_000)
        trackerRetry.uploadEvents()

        coEvery { mockClient.activity(capture(requests)) } returns Api.Response.getDefaultInstance()
        trackerRetry.uploadEventsOnReconnect()
        advanceTimeBy(1_000)
        assertThat(requests).hasSize(2)
        verify { trackerOffline.delete(1, "Event") }

        advanceTimeBy(120_000)
        assertThat(requests).hasSize(2)
    }

    @Test
    fun `reconnection on a network that never validated should respect the backoff`() = testScope.runTest {
        val requests = failingEventQueue()
        trackerRetry.uploadEvents()
        advanceTimeBy(1_000)

        trackerRetry.uploadEventsOnReconnect(validated = false)
        advanceTimeBy(1_000)
        assertThat(requests).hasSize(1)

        advanceTimeBy(60_000)
        assertThat(requests).hasSize(2)
        verify { trackerOffline.update(1, 2, "Event") }
    }

    @Test
    fun `queued reconnection pass should ignore the backoff`() = testScope.runTest {
        val requests = failingEventQueue()
        coEvery { mockClient.activity(capture(requests)) } coAnswers {
            delay(100)
            throw Exception("fail")
        }

        trackerRetry.uploadEvents()
        trackerRetry.uploadEventsOnReconnect()
        advanceTimeBy(1_000)

        assertThat(requests).hasSize(2)
    }

    @Test
    fun `pass queued during a failing pass should wait the backoff`() = testScope.runTest {
        val requests = failingEventQueue()
        coEvery { mockClient.activity(capture(requests)) } coAnswers {
            delay(100)
            throw Exception("fail")
        }

        trackerRetry.uploadEvents()
        trackerRetry.uploadEvents()
        advanceTimeBy(1_000)

        assertThat(requests).hasSize(1)
    }

    @Test
    fun `pass without failure should release the backoff`() = testScope.runTest {
        val requests = failingEventQueue()
        trackerRetry.uploadEvents()
        advanceTimeBy(1_000)
        coEvery { mockClient.activity(capture(requests)) } returns Api.Response.getDefaultInstance()
        trackerRetry.uploadEventsOnReconnect()
        advanceTimeBy(1_000)

        every { trackerOffline.getAllEvents() } returns listOf(EventOff(2, "a2", "y", null, null, "t", 0))
        trackerRetry.uploadEvents()
        advanceTimeBy(1_000)

        assertThat(requests).hasSize(3)
    }

    @Test
    fun `live identify success should release the backoff and resend the queue right away`() = testScope.runTest {
        val requests = failingEventQueue()
        tracker.setTrackerRetry(trackerRetry)
        trackerRetry.uploadEvents()
        advanceTimeBy(1_000)

        coEvery { mockClient.activity(capture(requests)) } returns Api.Response.getDefaultInstance()
        tracker.identify(Identify("user123"), null)
        advanceTimeBy(1_000)

        assertThat(requests.count { r -> r.activitiesList.any { it.hasTrack() } }).isEqualTo(2)
        verify { trackerOffline.delete(1, "Event") }
    }

    @Test
    fun `pass without android id should not arm the backoff`() = testScope.runTest {
        val requests = captureRequests("")
        every { trackerOffline.getAllEvents() } returns listOf(EventOff(1, "a1", "x", null, null, "t", 0))
        trackerRetry.uploadEvents()
        advanceTimeBy(1_000)

        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "device-1")
        trackerRetry.uploadEvents()
        advanceTimeBy(1_000)

        assertThat(requests).hasSize(1)
    }

    @Test
    fun `queued track and receipt should be resent with the original time`() = testScope.runTest {
        val requests = captureRequests("device-1")
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "a1", "purchase", null, null, "2026-11-27T10:00:00-0300", 0),
            EventOff(2, "a2", "receive-android-notification", null, NOTIF_JSON, "2026-11-27T10:05:00-0300", 0),
        )

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        val sent = requests.single().activitiesList.associate { it.id to it.timestamp.seconds }
        assertThat(sent["a1"]).isEqualTo(epochSeconds("2026-11-27T13:00:00Z"))
        assertThat(sent["a2"]).isEqualTo(epochSeconds("2026-11-27T13:05:00Z"))
    }

    @Test
    fun `events queued in the same second should be resent with distinct times, in order`() = testScope.runTest {
        val requests = captureRequests("device-1")
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "a1", "add_to_cart", null, null, "2026-11-27T10:00:00.100-0300", 0),
            EventOff(2, "a2", "purchase", null, null, "2026-11-27T10:00:00.900-0300", 0),
            EventOff(3, "a3", "legacy", null, null, "2026-11-27T10:00:01-0300", 0),
        )

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        val sent = requests.single().activitiesList.map {
            it.id to java.time.Instant.ofEpochSecond(it.timestamp.seconds, it.timestamp.nanos.toLong())
        }
        assertThat(sent.map { it.first }).containsExactly("a1", "a2", "a3").inOrder()
        assertThat(sent.map { it.second }).containsExactly(
            java.time.Instant.parse("2026-11-27T13:00:00.100Z"),
            java.time.Instant.parse("2026-11-27T13:00:00.900Z"),
            java.time.Instant.parse("2026-11-27T13:00:01Z"),
        ).inOrder()
    }

    @Test
    fun `queued row without a valid time should be sent with the current time`() = testScope.runTest {
        val requests = captureRequests("device-1")
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "a1", "x", null, null, "", 0),
            EventOff(2, "a2", "y", null, null, "t", 0),
        )
        val before = java.time.Instant.now().epochSecond

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        requests.single().activitiesList.forEach { assertThat(it.timestamp.seconds).isAtLeast(before) }
    }

    @Test
    fun `pass without user and without clicks should not log an error`() = testScope.runTest {
        captureRequests("device-1")
        val loggedOut = Tracker(trackerOffline, mockClient, ActivityMapper(context), AnonymousState(context), scope = testScope)
        val retry = TrackerRetry(loggedOut, trackerOffline, mockClient, ActivityMapper(context), 5, testScope)
        ShadowLog.clear()

        retry.uploadEvents()
        advanceUntilIdle()

        assertThat(ShadowLog.getLogsForTag("TrackerRetry").none { it.type == Log.ERROR }).isTrue()
    }

    @Test
    fun `pass without user and with pending clicks should log an error`() = testScope.runTest {
        captureRequests("device-1")
        every { trackerOffline.getAllNotificationRead() } returns listOf(NotificationReadOff(1, "c1", "n1", "", 0))
        val loggedOut = Tracker(trackerOffline, mockClient, ActivityMapper(context), AnonymousState(context), scope = testScope)
        val retry = TrackerRetry(loggedOut, trackerOffline, mockClient, ActivityMapper(context), 5, testScope)
        ShadowLog.clear()

        retry.uploadEvents()
        advanceUntilIdle()

        assertThat(ShadowLog.getLogsForTag("TrackerRetry").any { it.type == Log.ERROR }).isTrue()
        coVerify(exactly = 0) { mockClient.activity(any()) }
    }

    @Test
    fun `event of A queued before logout should go out with A after B logs in`() = testScope.runTest {
        val requests = captureRequests("device-1")
        val queue = mutableListOf<EventOff>()
        every { trackerOffline.event(any(), any(), any(), any(), any()) } answers {
            queue += EventOff(queue.size + 1, secondArg(), firstArg<Event>().action, null, null, thirdArg(), 0, arg(3), arg(4))
        }
        every { trackerOffline.getAllEvents() } answers { queue.toList().takeIf { it.isNotEmpty() } }
        every { trackerOffline.delete(any(), "Event") } answers { queue.removeAll { it.id == firstArg<Int>() } }
        coEvery { mockClient.activity(any()) } throws Exception("offline")
        tracker.id = "A"
        AnonymousState(context).identifiedUserId = "A"
        tracker.event(Event("purchase"))
        advanceUntilIdle()

        tracker.logout()
        tracker.id = "B"
        coEvery { mockClient.activity(capture(requests)) } returns Api.Response.getDefaultInstance()
        trackerRetry.uploadEventsOnReconnect()
        advanceUntilIdle()

        assertThat(requests.single().userId).isEqualTo("A")
        assertThat(queue).isEmpty()
    }

    @Test
    fun `track queued while the first identify of A was pending should go only with B, after the identify of B`() =
        testScope.runTest {
            val q = RealQueue()
            online = false
            q.tracker.identify(Identify("A"), null)
            advanceUntilIdle()
            q.tracker.event(Event("purchase"))
            advanceUntilIdle()
            q.tracker.identify(Identify("B"), null)
            advanceUntilIdle()

            online = true
            q.retry.uploadEventsOnReconnect()
            advanceUntilIdle()

            assertThat(q.requests.map { it.userId }).containsExactly("B", "B").inOrder()
            assertThat(q.requests[0].activitiesList.single().hasIdentify()).isTrue()
            assertThat(q.requests[1].activitiesList.single().track.event).isEqualTo("purchase")
            assertThat(q.db.getAllEvents()).isNull()
        }

    @Test
    fun `track queued while the first identify of A was pending should not go with A after logout`() =
        testScope.runTest {
            val q = RealQueue()
            online = false
            q.tracker.identify(Identify("A"), null)
            advanceUntilIdle()
            q.tracker.event(Event("purchase"))
            advanceUntilIdle()
            q.tracker.logout()
            advanceUntilIdle()

            online = true
            q.retry.uploadEventsOnReconnect()
            advanceUntilIdle()

            // Sem usuário a linha antiga fica na fila, como antes da coluna de dono.
            assertThat(q.requests).isEmpty()
            assertThat(q.db.getAllEvents()!!.single().userId).isNull()

            q.tracker.identify(Identify("B"), null)
            advanceUntilIdle()

            assertThat(q.requests.map { it.userId }.distinct()).containsExactly("B")
            assertThat(q.requests.any { r -> r.activitiesList.any { it.hasTrack() } }).isTrue()
            assertThat(q.db.getAllEvents()).isNull()
        }

    @Test
    fun `track of A already identified should keep A as owner after a failed repeated identify, logout and B`() =
        testScope.runTest {
            val q = RealQueue()
            q.tracker.identify(Identify("A"), null)
            advanceUntilIdle()
            online = false
            q.tracker.identify(Identify("A"), null)
            advanceUntilIdle()
            q.tracker.event(Event("purchase"))
            advanceUntilIdle()
            q.tracker.logout()
            q.tracker.identify(Identify("B"), null)
            advanceUntilIdle()
            q.requests.clear()

            online = true
            q.retry.uploadEventsOnReconnect()
            advanceUntilIdle()

            assertThat(q.requests.single { r -> r.activitiesList.any { it.hasTrack() } }.userId).isEqualTo("A")
            assertThat(q.requests.single { r -> r.activitiesList.any { it.hasIdentify() } }.userId).isEqualTo("B")
            assertThat(q.db.getAllEvents()).isNull()
        }

    @Test
    fun `track of A confirmed should keep A as owner after restart with a pending repeated identify`() =
        testScope.runTest {
            val q = RealQueue()
            q.tracker.identify(Identify("A"), null)
            advanceUntilIdle()
            online = false
            q.tracker.identify(Identify("A"), null)
            advanceUntilIdle()
            assertThat(q.db.getIdentify()!!.send).isFalse()

            // Novo processo: mesmo banco e mesmas preferências.
            val restarted = RealQueue(q.db)
            restarted.tracker.event(Event("purchase"))
            advanceUntilIdle()

            assertThat(q.db.getAllEvents()!!.single().userId).isEqualTo("A")
        }

    @Test
    fun `live track carrying the pending identify should confirm the user`() = testScope.runTest {
        val q = RealQueue()
        online = false
        q.tracker.identify(Identify("A"), null)
        advanceUntilIdle()
        assertThat(AnonymousState(context).identifiedUserId).isNull()

        online = true
        q.tracker.event(Event("purchase"))
        advanceUntilIdle()

        assertThat(q.requests.single().activitiesList.map { it.hasIdentify() }).containsExactly(true, false).inOrder()
        assertThat(AnonymousState(context).identifiedUserId).isEqualTo("A")
    }

    @Test
    fun `sent identify on disk should seed the owner even with identify of the same user before the load`() =
        testScope.runTest {
            // Instalação vinda da 3.8.0 com Dito.init seguido de identify(A) na hora.
            val db = TrackerOffline(context, useInMemoryDatabase = true, allowMainThreadQueries = true)
            db.identify(Identify("A"), send = true)
            val q = RealQueue(db)
            online = false
            q.tracker.identify(Identify("A"), null)
            q.tracker.event(Event("purchase"))
            advanceUntilIdle()

            assertThat(db.getAllEvents()!!.single().userId).isEqualTo("A")
        }

    /** Tracker e retry sobre o banco real (em memória); o ingest falha enquanto [online] é falso. */
    private inner class RealQueue(
        val db: TrackerOffline = TrackerOffline(context, useInMemoryDatabase = true, allowMainThreadQueries = true),
    ) {
        val tracker: Tracker
        val retry: TrackerRetry
        val requests = mutableListOf<Api.Request>()

        init {
            val mapper = ActivityMapper(context)
            tracker = Tracker(db, mockClient, mapper, AnonymousState(context), scope = testScope)
            retry = TrackerRetry(
                tracker,
                db,
                mockClient,
                mapper,
                5,
                testScope,
                isOnline = { online },
                now = { testScope.testScheduler.currentTime },
            )
            tracker.setTrackerRetry(retry)
            coEvery { mockClient.activity(any()) } coAnswers {
                if (!online) throw Exception("offline")
                requests += firstArg<Api.Request>()
                Api.Response.getDefaultInstance()
            }
        }
    }

    @Test
    fun `owned rows should go out in one request per owner, old rows with the current user`() = testScope.runTest {
        val requests = captureRequests("device-1")
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "a1", "x", null, null, "t", 0, userId = "A"),
            EventOff(2, "b1", "x", null, null, "t", 0, userId = "B"),
            EventOff(3, "a2", "x", null, null, "t", 0, userId = "A"),
            EventOff(4, "old", "x", null, null, "t", 0),
        )

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        val byUser = requests.associate { r -> r.userId to r.activitiesList.map { it.id } }
        assertThat(byUser).containsExactly("A", listOf("a1", "a2"), "B", listOf("b1"), "user123", listOf("old"))
        (1..4).forEach { verify { trackerOffline.delete(it, "Event") } }
    }

    @Test
    fun `failed owner group should spend a try only on its own rows`() = testScope.runTest {
        val requests = captureRequests("device-1")
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "a1", "x", null, null, "t", 0, userId = "A"),
            EventOff(2, "b1", "x", null, null, "t", 2, userId = "B"),
        )
        coEvery { mockClient.activity(capture(requests)) } answers {
            if (firstArg<Api.Request>().userId == "B") throw Exception("fail")
            Api.Response.getDefaultInstance()
        }

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        verify { trackerOffline.delete(1, "Event") }
        verify { trackerOffline.update(2, 3, "Event") }
        verify(exactly = 0) { trackerOffline.update(1, any(), "Event") }
    }

    @Test
    fun `queued receipt should be resent with the push user and the original time`() = testScope.runTest {
        val requests = captureRequests("device-1")
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "a1", PUSH_RECEIVE_EVENT, null, NOTIF_JSON, "2026-11-27T10:05:00-0300", 0, userId = "push-user"),
        )

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        val request = requests.single()
        assertThat(request.userId).isEqualTo("push-user")
        val activity = request.activitiesList.single { it.hasTrackPushReceipt() }
        assertThat(activity.trackPushReceipt.notification.identifier).isEqualTo("push-user")
        assertThat(activity.timestamp.seconds).isEqualTo(epochSeconds("2026-11-27T13:05:00Z"))
    }

    @Test
    fun `queued receipt without notification id should be deleted without sending nor spending a try`() =
        testScope.runTest {
            val requests = captureRequests("device-1")
            every { trackerOffline.getAllEvents() } returns listOf(
                EventOff(1, "a1", PUSH_RECEIVE_EVENT, null, """{"dispatch_id":"log1"}""", "t", 0, userId = "push-user"),
                EventOff(2, "a2", PUSH_RECEIVE_EVENT, null, null, "t", 0, anonymous = true),
            )

            trackerRetry.uploadEvents()
            advanceUntilIdle()

            assertThat(requests).isEmpty()
            verify { trackerOffline.delete(1, "Event") }
            verify { trackerOffline.delete(2, "Event") }
            verify(exactly = 0) { trackerOffline.update(any(), any(), any()) }
        }

    @Test
    fun `queued receipt of another owner should go with the identify of the owner first`() = testScope.runTest {
        val requests = captureRequests("device-1")
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "a1", PUSH_RECEIVE_EVENT, null, NOTIF_JSON, "t", 0, userId = "push-user"),
            EventOff(2, "a2", "purchase", null, null, "t", 0, userId = "user123"),
        )

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        val byUser = requests.associateBy { it.userId }
        val receipt = byUser.getValue("push-user").activitiesList
        assertThat(receipt.map { it.hasIdentify() }).containsExactly(true, false).inOrder()
        assertThat(receipt[1].id).isEqualTo("a1")
        assertThat(byUser.getValue("user123").activitiesList.none { it.hasIdentify() }).isTrue()
    }

    @Test
    fun `queued receipt of the user with a pending identify should carry that identify once`() = testScope.runTest {
        val requests = captureRequests("device-1")
        pendingIdentify()
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "a1", PUSH_RECEIVE_EVENT, null, NOTIF_JSON, "t", 0, userId = "user123"),
        )
        var calls = 0
        // O reenvio do identify sozinho falha; o recebimento leva o identify pendente.
        coEvery { mockClient.activity(capture(requests)) } answers {
            if (calls++ == 0) throw Exception("fail") else Api.Response.getDefaultInstance()
        }

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        val activities = requests.single { r -> r.activitiesList.any { it.hasTrackPushReceipt() } }.activitiesList
        assertThat(activities.count { it.hasIdentify() }).isEqualTo(1)
        assertThat(activities.first().hasIdentify()).isTrue()
        verify { trackerOffline.updateIdentify("user123", true) }
    }

    @Test
    fun `queued receipt with unreadable data should be deleted with its own log`() = testScope.runTest {
        val requests = captureRequests("device-1")
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "a1", PUSH_RECEIVE_EVENT, null, "not json", "t", 0, userId = "push-user"),
        )
        ShadowLog.clear()

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        assertThat(requests).isEmpty()
        verify { trackerOffline.delete(1, "Event") }
        val messages = ShadowLog.getLogsForTag("TrackerRetry").map { it.msg }
        assertThat(messages).contains("Entrega com dados ilegíveis apagada da fila.")
        assertThat(messages).doesNotContain("Entrega sem notification id apagada da fila.")
    }

    @Test
    fun `queued click should be resent with the click time, and without it with the current time`() =
        testScope.runTest {
            val requests = captureRequests("device-1")
            every { trackerOffline.getAllNotificationRead() } returns listOf(
                NotificationReadOff(1, "c1", "n1", "push-user", 0, timestamp = "2026-11-27T10:05:00.250-0300"),
                NotificationReadOff(2, "c2", "n2", "push-user", 0),
            )
            val before = java.time.Instant.now().epochSecond

            trackerRetry.uploadEvents()
            advanceUntilIdle()

            val sent = requests.single().activitiesList.associateBy { it.id }
            val clicked = sent.getValue("c1").timestamp
            assertThat(java.time.Instant.ofEpochSecond(clicked.seconds, clicked.nanos.toLong()))
                .isEqualTo(java.time.Instant.parse("2026-11-27T13:05:00.250Z"))
            assertThat(sent.getValue("c2").timestamp.seconds).isAtLeast(before)
        }

    @Test
    fun `queued click without login should be resent with its identifier`() = testScope.runTest {
        val requests = captureRequests("device-1")
        every { trackerOffline.getAllNotificationRead() } returns listOf(NotificationReadOff(1, "c1", "n1", "push-user", 0))
        val loggedOut = Tracker(trackerOffline, mockClient, ActivityMapper(context), AnonymousState(context), scope = testScope)
        val retry = TrackerRetry(loggedOut, trackerOffline, mockClient, ActivityMapper(context), 5, testScope)

        retry.uploadEvents()
        advanceUntilIdle()

        assertThat(requests.single().userId).isEqualTo("push-user")
        verify { trackerOffline.delete(1, "NotificationRead") }
    }

    @Test
    fun `queued click of A with B logged in should go out with A`() = testScope.runTest {
        val requests = captureRequests("device-1")
        tracker.id = "B"
        every { trackerOffline.getAllNotificationRead() } returns listOf(
            NotificationReadOff(1, "c1", "n1", "A", 0),
            NotificationReadOff(2, "c2", "n2", "B", 0),
        )

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        val byUser = requests.associate { r -> r.userId to r.activitiesList.map { it.id } }
        assertThat(byUser).containsExactly("A", listOf("c1"), "B", listOf("c2"))
    }

    @Test
    fun `failed pending identify should hold the owner events, spend a try and arm the backoff`() =
        testScope.runTest {
            val requests = captureRequests("device-1")
            pendingIdentify()
            every { trackerOffline.getAllEvents() } returns listOf(
                EventOff(1, "own", "purchase", null, null, "t", 0, userId = "user123"),
                EventOff(2, "old", "purchase", null, null, "t", 0),
                EventOff(3, "other", "purchase", null, null, "t", 0, userId = "A"),
            )
            coEvery { mockClient.activity(capture(requests)) } answers {
                if (firstArg<Api.Request>().activitiesList.any { it.hasIdentify() }) throw Exception("fail")
                Api.Response.getDefaultInstance()
            }

            trackerRetry.uploadEvents()
            advanceTimeBy(1_000)

            val sent = requests.flatMap { r -> r.activitiesList.filter { !it.hasIdentify() }.map { it.id } }
            assertThat(sent).containsExactly("other")
            verify { trackerOffline.update(1, 1, "Event") }
            verify { trackerOffline.update(2, 1, "Event") }
            verify(exactly = 0) { trackerOffline.delete(1, "Event") }
            verify(exactly = 0) { trackerOffline.delete(2, "Event") }

            val before = requests.size
            trackerRetry.uploadEvents()
            advanceTimeBy(1_000)
            assertThat(requests).hasSize(before)
        }

    @Test
    fun `pending identify sent by a receipt in the same pass should release the held events and the backoff`() =
        testScope.runTest {
            val requests = captureRequests("device-1")
            pendingIdentify()
            every { trackerOffline.getAllEvents() } returns listOf(
                EventOff(1, "own", "purchase", null, null, "t", 0, userId = "user123"),
                EventOff(2, "old", "purchase", null, null, "t", 0),
                EventOff(3, "other", "purchase", null, null, "t", 0, userId = "A"),
                EventOff(4, "rcpt", PUSH_RECEIVE_EVENT, null, NOTIF_JSON, "t", 0, userId = "user123"),
            )
            every { trackerOffline.getAllNotificationRead() } returns listOf(NotificationReadOff(5, "c1", "n1", "user123", 0))
            var calls = 0
            coEvery { mockClient.activity(capture(requests)) } answers {
                if (calls++ == 0) throw Exception("fail") else Api.Response.getDefaultInstance()
            }

            trackerRetry.uploadEvents()
            advanceTimeBy(1_000)

            val sent = requests.flatMap { r -> r.activitiesList.filter { !it.hasIdentify() }.map { it.id } }
            assertThat(sent).containsExactly("other", "rcpt", "c1", "own", "old")
            verify { trackerOffline.delete(1, "Event") }
            verify { trackerOffline.delete(2, "Event") }
            verify(exactly = 0) { trackerOffline.update(any(), any(), "Event") }

            val before = requests.size
            trackerRetry.uploadEvents()
            advanceTimeBy(1_000)
            assertThat(requests.size).isGreaterThan(before)
        }

    @Test
    fun `events held by an identify that always fails should be dropped after the retry limit`() =
        testScope.runTest {
            val requests = captureRequests("device-1")
            pendingIdentify()
            var row = EventOff(1, "own", "purchase", null, null, "t", 0, userId = "user123")
            every { trackerOffline.getAllEvents() } answers { listOf(row) }
            every { trackerOffline.update(1, any(), "Event") } answers { row = row.copy(retry = secondArg()) }
            coEvery { mockClient.activity(capture(requests)) } throws Exception("fail")

            repeat(6) {
                trackerRetry.uploadEventsOnReconnect()
                advanceUntilIdle()
            }

            verify { trackerOffline.delete(1, "Event") }
            assertThat(requests.none { r -> r.activitiesList.any { it.hasTrack() } }).isTrue()
        }

    @Test
    fun `queued click of the user with a pending identify should go out without it`() = testScope.runTest {
        val requests = captureRequests("device-1")
        pendingIdentify()
        every { trackerOffline.getAllNotificationRead() } returns listOf(
            NotificationReadOff(1, "c1", "n1", "user123", 0, timestamp = "2026-11-27T10:05:00.250-0300"),
        )
        // O reenvio do identify sozinho falha; o clique sai mesmo assim, sem ele (como no iOS).
        coEvery { mockClient.activity(capture(requests)) } answers {
            if (firstArg<Api.Request>().activitiesList.any { it.hasIdentify() }) throw Exception("fail")
            Api.Response.getDefaultInstance()
        }

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        val request = requests.single { r -> r.activitiesList.any { it.hasTrackPushClick() } }
        assertThat(request.userId).isEqualTo("user123")
        val click = request.activitiesList.single()
        assertThat(click.id).isEqualTo("c1")
        assertThat(click.trackPushClick.notification.identifier).isEqualTo("user123")
        assertThat(java.time.Instant.ofEpochSecond(click.timestamp.seconds, click.timestamp.nanos.toLong()))
            .isEqualTo(java.time.Instant.parse("2026-11-27T13:05:00.250Z"))
        verify(exactly = 0) { trackerOffline.updateIdentify(any(), any()) }
        verify { trackerOffline.delete(1, "NotificationRead") }
    }

    @Test
    fun `queued click of another owner should not carry an identify`() = testScope.runTest {
        val requests = captureRequests("device-1")
        every { trackerOffline.getAllNotificationRead() } returns listOf(NotificationReadOff(1, "c1", "n1", "push-user", 0))

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        assertThat(requests.single().activitiesList.none { it.hasIdentify() }).isTrue()
    }

    private fun epochSeconds(iso: String) = java.time.Instant.parse(iso).epochSecond

    /** Fila com um evento cujo envio sempre falha; a linha guarda o retry gasto. */
    private fun failingEventQueue(): MutableList<Api.Request> {
        val requests = captureRequests("device-1")
        var row = EventOff(1, "a1", "x", null, null, "t", 0)
        every { trackerOffline.getAllEvents() } answers { listOf(row) }
        every { trackerOffline.update(1, any(), "Event") } answers { row = row.copy(retry = secondArg()) }
        coEvery { mockClient.activity(capture(requests)) } throws Exception("fail")
        return requests
    }

    @Test
    fun `without android id, queue above the limit should drop the oldest rows without spending attempts`() =
        testScope.runTest {
            captureRequests("")
            val recent = Date().formatToISO()
            every { trackerOffline.getAllEvents() } returns (1..TrackerRetry.MAX_QUEUE_ROWS_WITHOUT_DEVICE_ID + 2)
                .map { EventOff(it, "a$it", "x", null, null, recent, 0) }
                .reversed()
            every { trackerOffline.getAllNotificationRead() } returns
                (1..TrackerRetry.MAX_QUEUE_ROWS_WITHOUT_DEVICE_ID + 1).map { NotificationReadOff(it, "a$it", "n", "i", 0) }

            trackerRetry.uploadEvents()
            advanceUntilIdle()

            verify { trackerOffline.delete(1, "Event") }
            verify { trackerOffline.delete(2, "Event") }
            verify { trackerOffline.delete(1, "NotificationRead") }
            verify(exactly = 3) { trackerOffline.delete(any(), any()) }
            verify(exactly = 0) { trackerOffline.update(any(), any(), any()) }
            coVerify(exactly = 0) { mockClient.activity(any()) }
        }

    @Test
    fun `without android id, events older than the age limit should be dropped`() = testScope.runTest {
        captureRequests("")
        val ageLimit = TimeUnit.DAYS.toMillis(TrackerRetry.MAX_QUEUE_AGE_DAYS_WITHOUT_DEVICE_ID)
        val old = Date(System.currentTimeMillis() - ageLimit - TimeUnit.DAYS.toMillis(1)).formatToISO()
        val recent = Date().formatToISO()
        every { trackerOffline.getAllEvents() } returns listOf(
            EventOff(1, "old", "x", null, null, old, 0, anonymous = true),
            EventOff(2, "recent", "x", null, null, recent, 0),
            EventOff(3, "undated", "x", null, null, "t", 0),
            EventOff(4, "exhausted", "x", null, null, recent, 5),
        )

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        verify { trackerOffline.delete(1, "Event") }
        verify { trackerOffline.delete(4, "Event") }
        verify(exactly = 2) { trackerOffline.delete(any(), any()) }
        verify(exactly = 0) { trackerOffline.update(any(), any(), any()) }
        coVerify(exactly = 0) { mockClient.activity(any()) }
    }

    @Test
    fun `without android id, clicks older than the age limit should be dropped`() = testScope.runTest {
        captureRequests("")
        val ageLimit = TimeUnit.DAYS.toMillis(TrackerRetry.MAX_QUEUE_AGE_DAYS_WITHOUT_DEVICE_ID)
        val old = Date(System.currentTimeMillis() - ageLimit - TimeUnit.DAYS.toMillis(1)).formatToISO()
        every { trackerOffline.getAllNotificationRead() } returns listOf(
            NotificationReadOff(1, "old", "n", "i", 0, timestamp = old),
            NotificationReadOff(2, "recent", "n", "i", 0, timestamp = Date().formatToISO()),
            NotificationReadOff(3, "undated", "n", "i", 0),
        )

        trackerRetry.uploadEvents()
        advanceUntilIdle()

        verify { trackerOffline.delete(1, "NotificationRead") }
        verify(exactly = 1) { trackerOffline.delete(any(), any()) }
        coVerify(exactly = 0) { mockClient.activity(any()) }
    }

    @Test
    fun `android id showing up should flush the queue and the pending identify without a new upload call`() =
        testScope.runTest {
            val requests = captureRequests("")
            pendingIdentify()
            every { trackerOffline.getAllEvents() } returns listOf(EventOff(1, "a1", "x", null, null, "t", 0))
            trackerRetry.uploadEvents()
            advanceUntilIdle()
            coVerify(exactly = 0) { mockClient.activity(any()) }

            Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "device-1")
            tracker.notificationClick("n1", "r1", "user123")
            advanceUntilIdle()

            verify { trackerOffline.updateIdentify("user123", true) }
            verify { trackerOffline.delete(1, "Event") }
            assertThat(requests.flatMap { it.activitiesList }.map { it.id }).contains("a1")
        }

    @Test
    fun `android id showing up on a live identify should flush once, after the identify`() = testScope.runTest {
        val requests = captureRequests("")
        every { trackerOffline.getAllEvents() } returns listOf(EventOff(1, "a1", "x", null, null, "t", 0))
        trackerRetry.uploadEvents()
        advanceUntilIdle()

        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "device-1")
        tracker.identify(Identify("user123"), null)
        advanceUntilIdle()

        // Uma leitura na poda sem device_id e uma no único flush.
        verify(exactly = 2) { trackerOffline.getAllEvents() }
        assertThat(requests.first().activitiesList.single().hasIdentify()).isTrue()
        assertThat(requests.last().activitiesList.map { it.id }).containsExactly("a1")
    }

    @Test
    fun `android id showing up on a failed live identify should still flush the queue`() = testScope.runTest {
        captureRequests("")
        trackerRetry.uploadEvents()
        advanceUntilIdle()
        coEvery { mockClient.activity(any()) } throws Exception("err")

        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "device-1")
        tracker.identify(Identify("user123"), null)
        advanceUntilIdle()

        verify(exactly = 2) { trackerOffline.getAllNotificationRead() }
    }

    /** Identify do disco ainda não enviado, que passa a `send = true` quando o SDK o confirma. */
    private fun pendingIdentify() {
        var stored = storedIdentify().copy(send = false)
        every { trackerOffline.getIdentify() } answers { stored }
        every { trackerOffline.updateIdentify(any(), any()) } answers { stored = stored.copy(send = secondArg()) }
    }

    private fun captureRequests(androidId: String): MutableList<Api.Request> {
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, androidId)
        every { trackerOffline.getIdentify() } returns null
        every { trackerOffline.getAllEvents() } returns null
        every { trackerOffline.getAllNotificationRead() } returns null
        val requests = mutableListOf<Api.Request>()
        coEvery { mockClient.activity(capture(requests)) } returns Api.Response.getDefaultInstance()
        return requests
    }

    @Test
    fun `uploadEvents should check all types`() = testScope.runTest {
        every { trackerOffline.getIdentify() } returns null
        every { trackerOffline.getAllEvents() } returns null
        every { trackerOffline.getAllNotificationRead() } returns null

        trackerRetry.uploadEvents()

        advanceUntilIdle()
        verify { trackerOffline.getIdentify() }
        verify { trackerOffline.getAllEvents() }
        verify { trackerOffline.getAllNotificationRead() }
    }

    private companion object {
        val BRAND_A = StoredCredential("brand-a-key", "")
        val BRAND_B = StoredCredential("brand-b-key", "")
        val LEGACY_A = StoredCredential.of("brand-a-key", "hash-a")
        const val NOTIF_JSON = """{"dispatch_id":"log1","notification_id":"n1","notification_name":"Campanha"}"""
    }
}
