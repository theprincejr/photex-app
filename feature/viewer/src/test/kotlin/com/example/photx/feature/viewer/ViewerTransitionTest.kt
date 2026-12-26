package com.example.photx.feature.viewer

import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

class ViewerTransitionTest {
    @Test
    fun `given wide and tall photos_when fitted_then the limiting side fills the screen`() {
        val screen = Size(1000f, 2000f)
        assertEquals(Size(1000f, 500f), fittedPhotoSize(screen, aspectRatio = 2f))
        assertEquals(Size(500f, 2000f), fittedPhotoSize(screen, aspectRatio = 0.25f))
    }
}
