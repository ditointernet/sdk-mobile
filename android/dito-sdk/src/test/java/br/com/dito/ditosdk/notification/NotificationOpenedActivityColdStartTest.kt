package br.com.dito.ditosdk.notification

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import br.com.dito.ditosdk.Dito
import br.com.dito.ditosdk.DitoCredentialStore
import br.com.dito.ditosdk.StoredCredential
import br.com.dito.ditosdk.service.MobileIngestClient
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import mobileingest.v1.Api
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "pt-rBR")
class NotificationOpenedActivityColdStartTest {

    private lateinit var context: Context
    private val fakeClient = mockk<MobileIngestClient>()

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "device-1")
        resetDitoState()
        mockkObject(MobileIngestClient.Companion)
        every { MobileIngestClient.withXApiKey(any(), any(), any()) } returns fakeClient
        every { MobileIngestClient.withLegacyAuth(any(), any(), any(), any()) } returns fakeClient
        coEvery { fakeClient.activity(any()) } returns Api.Response.getDefaultInstance()
    }

    @After
    fun tearDown() {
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

    private fun tapIntent(): Intent = Intent(context, NotificationOpenedActivity::class.java).apply {
        putExtra(Dito.DITO_NOTIFICATION_ID, "brand-a-notification")
        putExtra(Dito.DITO_NOTIFICATION_REFERENCE, "ref-a")
        putExtra(Dito.DITO_USER_ID, "seller-a")
        putExtra(Dito.DITO_DEEP_LINK, "app://dito/case")
    }

    @Test
    fun `toque com o app fechado e sem credencial no build envia o clique com a ultima chave gravada`() {
        DitoCredentialStore.save(context, StoredCredential("brand-a-key", ""))

        val controller = Robolectric.buildActivity(NotificationOpenedActivity::class.java, tapIntent()).create()

        assertThat(Dito.isInitialized()).isTrue()
        verify(exactly = 1) { MobileIngestClient.withXApiKey("brand-a-key", context.packageName, null) }
        coVerify(timeout = 2_000) { fakeClient.activity(match { it.userId == "seller-a" }) }
        controller.destroy()
    }

    @Test
    fun `toque com o app fechado sem credencial nenhuma abre o app sem registrar o clique`() {
        val launcher = ComponentName(context, "br.com.dito.ditosdk.LauncherActivity")
        shadowOf(context.packageManager).apply {
            addActivityIfNotPresent(launcher)
            addIntentFilterForActivity(
                launcher,
                IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
            )
        }

        val controller = Robolectric.buildActivity(NotificationOpenedActivity::class.java, tapIntent()).create()

        assertThat(Dito.isInitialized()).isFalse()
        verify(exactly = 0) { MobileIngestClient.withXApiKey(any(), any(), any()) }
        verify(exactly = 0) { MobileIngestClient.withLegacyAuth(any(), any(), any(), any()) }
        val opened = shadowOf(controller.get()).nextStartedActivity
        assertThat(opened.component).isEqualTo(launcher)
        assertThat(opened.getStringExtra(Dito.DITO_NOTIFICATION_ID)).isEqualTo("brand-a-notification")
        assertThat(controller.get().isFinishing).isTrue()
        controller.destroy()
    }
}
