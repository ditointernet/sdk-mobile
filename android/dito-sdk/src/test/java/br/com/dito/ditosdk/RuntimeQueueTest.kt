package br.com.dito.ditosdk

import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import br.com.dito.ditosdk.service.MobileIngestClient
import br.com.dito.ditosdk.tracking.AnonymousState
import br.com.dito.ditosdk.tracking.TrackerOffline
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import mobileingest.v1.Api
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RuntimeQueueTest {

    private lateinit var context: Context
    private lateinit var queue: TrackerOffline

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "device-1")
        resetDitoState()
        mockkObject(MobileIngestClient.Companion)
        queue = TrackerOffline(context, allowMainThreadQueries = true)
    }

    @After
    fun tearDown() {
        queue.database.close()
        unmockkObject(MobileIngestClient.Companion)
        resetDitoState()
    }

    private fun resetDitoState() {
        listOf("apiKey" to "", "apiSecret" to "", "tracker" to null, "trackerSignature" to null, "trackerSettings" to null)
            .forEach { (name, value) ->
                val field = Dito::class.java.getDeclaredField(name)
                field.isAccessible = true
                field.set(null, value)
            }
    }

    private fun okClient(): MobileIngestClient = mockk<MobileIngestClient>().also {
        coEvery { it.activity(any()) } returns Api.Response.getDefaultInstance()
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "condição não atendida em 5s" }
            Thread.sleep(20)
        }
    }

    private fun Api.Request.tracks(event: String) = activitiesList.any { it.hasTrack() && it.track.event == event }

    @Test
    fun `evento da marca A com usuario identificado sai com a chave e o usuario de A depois da troca para B`() {
        val offlineA = mockk<MobileIngestClient>()
        coEvery { offlineA.activity(match { it.tracks("venda-a") }) } throws Exception("sem rede")
        coEvery { offlineA.activity(match { !it.tracks("venda-a") }) } returns Api.Response.getDefaultInstance()
        val resentA = okClient()
        val clientB = okClient()
        every { MobileIngestClient.withXApiKey("brand-a-key", any(), any()) } returnsMany listOf(offlineA, resentA)
        every { MobileIngestClient.withXApiKey("brand-b-key", any(), any()) } returns clientB

        Dito.init(context, "brand-a-key")
        Dito.identify(Identify("seller-a"), null)
        waitUntil { queue.getIdentify()?.send == true }
        Dito.track(Event("venda-a"))
        waitUntil { queue.getAllEvents()?.any { it.action == "venda-a" && it.userId == "seller-a" } == true }

        Dito.init(context, "brand-b-key")

        coVerify(timeout = 5_000) { resentA.activity(match { it.userId == "seller-a" && it.tracks("venda-a") }) }
        coVerify(exactly = 0) { clientB.activity(match { it.tracks("venda-a") }) }
        waitUntil { queue.getAllEvents() == null }
    }

    @Test
    fun `evento e identify da marca A sem identify aceito esperam a chave de A voltar e B nao usa o usuario de A`() {
        val offlineA = mockk<MobileIngestClient>()
        coEvery { offlineA.activity(any()) } throws Exception("sem rede")
        val sentA = mutableListOf<Api.Request>()
        val resentA = mockk<MobileIngestClient>()
        coEvery { resentA.activity(capture(sentA)) } returns Api.Response.getDefaultInstance()
        val sentB = mutableListOf<Api.Request>()
        val clientB = mockk<MobileIngestClient>()
        coEvery { clientB.activity(capture(sentB)) } returns Api.Response.getDefaultInstance()
        every { MobileIngestClient.withXApiKey("brand-a-key", any(), any()) } returnsMany listOf(offlineA, resentA)
        every { MobileIngestClient.withXApiKey("brand-b-key", any(), any()) } returns clientB

        Dito.init(context, "brand-a-key")
        Dito.identify(Identify("seller-a"), null)
        Dito.track(Event("venda-a"))
        waitUntil { queue.getAllEvents()?.any { it.action == "venda-a" } == true }
        queue.event(Event("sentinela-b"), "sentinela-b", "t", userId = "seller-b", credential = StoredCredential("brand-b-key", ""))

        Dito.init(context, "brand-b-key")
        waitUntil { sentB.any { it.tracks("sentinela-b") } }
        Dito.track(Event("venda-b"))
        waitUntil { sentB.any { it.tracks("venda-b") } }

        check(sentB.single { it.tracks("venda-b") }.userId.isEmpty())
        check(sentB.none { it.userId == "seller-a" || it.tracks("venda-a") || it.identifies("seller-a") })
        check(sentA.isEmpty())
        check(queue.getAllEvents()?.single { it.action == "venda-a" }?.userId == null)
        check(queue.getIdentify()?.send == false)

        Dito.init(context, "brand-a-key")

        waitUntil { queue.getAllEvents() == null }
        val identifyAt = sentA.indexOfFirst { it.identifies("seller-a") }
        val trackAt = sentA.indexOfFirst { it.userId == "seller-a" && it.tracks("venda-a") }
        check(identifyAt in 0 until trackAt) { "identify de seller-a deveria sair antes do evento: $identifyAt, $trackAt" }
        check(sentB.none { it.tracks("venda-a") || it.identifies("seller-a") })
    }

    private fun Api.Request.identifies(user: String) = userId == user && activitiesList.any { it.hasIdentify() }

    private fun Api.Request.registers(token: String) =
        activitiesList.any { it.hasTokenRegister() && it.tokenRegister.token == token }

    private fun capturingClient(sent: MutableList<Api.Request>): MobileIngestClient = mockk<MobileIngestClient>().also {
        coEvery { it.activity(capture(sent)) } returns Api.Response.getDefaultInstance()
    }

    @Test
    fun `vendedor confirmado na marca A cadastra o token e sai identificado na marca B com o mesmo user_id`() {
        val sentA = mutableListOf<Api.Request>()
        val sentB = mutableListOf<Api.Request>()
        every { MobileIngestClient.withXApiKey("brand-a-key", any(), any()) } returns capturingClient(sentA)
        every { MobileIngestClient.withXApiKey("brand-b-key", any(), any()) } returns capturingClient(sentB)
        val state = AnonymousState(context)

        Dito.init(context, "brand-a-key")
        Dito.identify(Identify("seller-x"), null)
        waitUntil { queue.getIdentify()?.send == true }
        Dito.registerDevice("token-1")
        waitUntil { state.confirmedUserId == "seller-x" && state.confirmedToken == "token-1" }

        Dito.init(context, "brand-b-key")
        Dito.identify(Identify("seller-x"), null)

        waitUntil { sentB.any { it.userId == "seller-x" && it.registers("token-1") } }
        assertThat(sentB.any { it.identifies("seller-x") }).isTrue()
        assertThat(sentA.count { it.registers("token-1") }).isEqualTo(1)
        waitUntil { state.confirmedUserId == "seller-x" && state.identifiedUserId == "seller-x" }
    }

    @Test
    fun `initialize com a mesma credencial nao zera o usuario nem o token confirmados`() {
        every { MobileIngestClient.withXApiKey(any(), any(), any()) } returns okClient()
        val state = AnonymousState(context)
        Dito.init(context, "brand-a-key")
        state.setConfirmed("seller-x", "token-1")
        state.identifiedUserId = "seller-x"
        state.identifyMark = "device-1|versao"

        Dito.init(context, "brand-a-key")

        assertThat(listOf(state.confirmedUserId, state.confirmedToken)).containsExactly("seller-x", "token-1").inOrder()
        assertThat(state.identifiedUserId).isEqualTo("seller-x")
        assertThat(state.identifyMark).isEqualTo("device-1|versao")
    }

    @Test
    fun `initialize com outra credencial zera o usuario, o token confirmado e o identify anonimo`() {
        every { MobileIngestClient.withXApiKey(any(), any(), any()) } returns okClient()
        val state = AnonymousState(context)
        Dito.init(context, "brand-a-key")
        state.lastToken = "token-1"
        state.setConfirmed("seller-x", "token-1")
        state.identifiedUserId = "seller-x"
        state.identifyMark = "device-1|versao"

        Dito.init(context, "brand-b-key")

        assertThat(listOf(state.confirmedUserId, state.confirmedToken)).containsExactly(null, null)
        assertThat(state.identifiedUserId).isNull()
        assertThat(state.identifyMark).isNull()
        assertThat(state.lastToken).isEqualTo("token-1")
    }
}
