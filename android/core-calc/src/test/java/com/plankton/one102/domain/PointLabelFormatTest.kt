package com.plankton.one102.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class PointLabelFormatTest {

    @Test
    fun zeroDepthNeverFormatsAsZeroPointZeroZeroZeroZeroZero() {
        assertEquals("0", formatDepthForLabel(0.0))
        assertEquals("0", formatDepthForLabel(-0.0))
        assertEquals("SS1-0", buildStratifiedLabel("SS1", 0.0))
        assertEquals("1-0.3", buildStratifiedLabel("1", 0.3))
        assertEquals("1-10", buildStratifiedLabel("1", 10.0))
    }
}
