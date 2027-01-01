package com.cl0de.app

import com.cl0de.app.data.Refusal
import org.junit.Assert.assertEquals
import org.junit.Test

class RefusalTest {
    @Test fun deepCreditGoneIsAUsedUpAllowance() {
        assertEquals(Refusal.Kind.FreeCap, Refusal.of("insufficient_credits", true))
        assertEquals(Refusal.Kind.FreeCap, Refusal.of("402 insufficient credits", true))
    }

    @Test fun aDeadZenKeyStaysItsOwnThing() {
        assertEquals(Refusal.Kind.BadKey, Refusal.of("Invalid credential", true))
    }
}
