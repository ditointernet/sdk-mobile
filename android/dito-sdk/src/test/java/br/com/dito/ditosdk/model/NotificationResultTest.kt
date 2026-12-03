package br.com.dito.ditosdk.model

import br.com.dito.ditosdk.NotificationResult
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class NotificationResultTest {

    @Test
    fun `NotificationResult should store notificationId`() {
        val result = NotificationResult(
            notificationId = "notif123",
            reference = "ref123",
            deepLink = "https://example.com"
        )

        assertThat(result.notificationId).isEqualTo("notif123")
    }

    @Test
    fun `NotificationResult should store reference`() {
        val result = NotificationResult(
            notificationId = "notif123",
            reference = "ref123",
            deepLink = "https://example.com"
        )

        assertThat(result.reference).isEqualTo("ref123")
    }

    @Test
    fun `NotificationResult should store deepLink`() {
        val result = NotificationResult(
            notificationId = "notif123",
            reference = "ref123",
            deepLink = "https://example.com"
        )

        assertThat(result.deepLink).isEqualTo("https://example.com")
    }

    @Test
    fun `NotificationResult should allow empty strings`() {
        val result = NotificationResult(
            notificationId = "",
            reference = "",
            deepLink = ""
        )

        assertThat(result.notificationId).isEmpty()
        assertThat(result.reference).isEmpty()
        assertThat(result.deepLink).isEmpty()
    }

    @Test
    fun `construtor da 3_9_0 com seis parametros deixa userId, logId e notificationName vazios`() {
        val result = NotificationResult(
            "notif123",
            "ref123",
            "https://example.com",
            "comprar_agora",
            "Comprar agora",
            mapOf("cupom" to "DITO10"),
        )

        assertThat(result.notificationId).isEqualTo("notif123")
        assertThat(result.reference).isEqualTo("ref123")
        assertThat(result.deepLink).isEqualTo("https://example.com")
        assertThat(result.actionId).isEqualTo("comprar_agora")
        assertThat(result.actionLabel).isEqualTo("Comprar agora")
        assertThat(result.customData).containsExactly("cupom", "DITO10")
        assertThat(result.userId).isEmpty()
        assertThat(result.logId).isEmpty()
        assertThat(result.notificationName).isEmpty()
    }

    @Test
    fun `mantem no bytecode o construtor de seis parametros do AAR da 3_9_0`() {
        val string = String::class.java

        val constructor = NotificationResult::class.java.getConstructor(
            string, string, string, string, string, Map::class.java,
        )
        val result = constructor.newInstance("notif123", "ref123", "", "", "", emptyMap<String, String>())

        assertThat(result.notificationId).isEqualTo("notif123")
        assertThat(result.userId).isEmpty()
    }
}
