package br.com.dito.ditosdk.tracking

import android.app.Activity
import com.google.common.truth.Truth.assertThat
import io.mockk.mockk
import org.junit.Test

class ForegroundTriggerTest {

    @Test
    fun `should fire only when the first activity starts`() {
        var fired = 0
        val trigger = ForegroundTrigger { fired++ }
        val first = mockk<Activity>()
        val second = mockk<Activity>()

        trigger.onActivityStarted(first)
        assertThat(fired).isEqualTo(1)

        trigger.onActivityStarted(second)
        trigger.onActivityStopped(first)
        assertThat(fired).isEqualTo(1)

        trigger.onActivityStopped(second)
        trigger.onActivityStarted(first)
        assertThat(fired).isEqualTo(2)
    }
}
