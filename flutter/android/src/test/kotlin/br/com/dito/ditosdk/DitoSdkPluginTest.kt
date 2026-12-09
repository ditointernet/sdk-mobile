package br.com.dito.ditosdk

import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.ArgumentMatchers.isNull
import org.mockito.Mockito
import kotlin.test.Test
import kotlin.test.assertEquals

internal class DitoSdkPluginTest {
    @Test
    fun onMethodCall_getPlatformVersion_returnsExpectedValue() {
        val plugin = DitoSdkPlugin()

        val call = MethodCall("getPlatformVersion", null)
        val mockResult: MethodChannel.Result = Mockito.mock(MethodChannel.Result::class.java)
        plugin.onMethodCall(call, mockResult)

        Mockito.verify(mockResult).success("Android " + android.os.Build.VERSION.RELEASE)
    }

    /** Plugin com a SDK e a main thread falsas; o callback da SDK fica guardado para o teste disparar. */
    private class Harness {
        val plugin = DitoSdkPlugin()
        val result: MethodChannel.Result = Mockito.mock(MethodChannel.Result::class.java)
        var sentToken: String? = null
        var sdkCallback: ((DitoOperationStatus?, Throwable?) -> Unit)? = null
        var mainThreadPosts = 0

        init {
            plugin.unregisterDevice = { token, callback ->
                sentToken = token
                sdkCallback = callback
            }
            plugin.runOnMainThread = { block ->
                mainThreadPosts++
                block()
            }
        }

        fun callUnregister(token: String?) {
            plugin.onMethodCall(MethodCall("unregisterDeviceToken", mapOf("token" to token)), result)
        }
    }

    @Test
    fun unregisterDeviceToken_waitsForSdkCallbackBeforeReplying() {
        val h = Harness()

        h.callUnregister("fcm-token")

        assertEquals("fcm-token", h.sentToken)
        Mockito.verifyNoInteractions(h.result)
    }

    @Test
    fun unregisterDeviceToken_repliesSuccessOnMainThreadWhenSent() {
        val h = Harness()
        h.callUnregister("fcm-token")

        h.sdkCallback!!.invoke(DitoOperationStatus.SENT, null)

        assertEquals(1, h.mainThreadPosts)
        Mockito.verify(h.result).success(null)
        Mockito.verifyNoMoreInteractions(h.result)
    }

    @Test
    fun unregisterDeviceToken_repliesNetworkErrorWhenSendFails() {
        val h = Harness()
        h.callUnregister("fcm-token")

        h.sdkCallback!!.invoke(null, java.io.IOException("Unable to resolve host"))

        assertEquals(1, h.mainThreadPosts)
        Mockito.verify(h.result).error(
            eq("NETWORK_ERROR"),
            eq("Failed to unregister device token: Unable to resolve host"),
            isNull()
        )
        Mockito.verifyNoMoreInteractions(h.result)
    }

    @Test
    fun unregisterDeviceToken_repliesOnceWhenSdkThrowsImmediately() {
        val h = Harness()
        h.plugin.unregisterDevice = { _, _ -> throw IllegalStateException("not initialized") }

        h.callUnregister("fcm-token")

        Mockito.verify(h.result).error(eq("NETWORK_ERROR"), anyString(), isNull())
        Mockito.verifyNoMoreInteractions(h.result)
        assertEquals(0, h.mainThreadPosts)
    }

    @Test
    fun unregisterDeviceToken_rejectsEmptyTokenWithoutCallingSdk() {
        val h = Harness()

        h.callUnregister("")

        assertEquals(null, h.sentToken)
        Mockito.verify(h.result).error(eq("INVALID_PARAMETERS"), anyString(), isNull())
    }
}
