package com.example.photx.core.ui

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.toSize

/**
 * Knows where each photo currently sits on screen, so the viewer can grow out of the tapped tile and
 * shrink back into it. Positions are only worked out when asked for, which keeps scrolling free.
 */
@Stable
public class PhotxMediaOrigins {
    private val tiles = mutableMapOf<String, Tile>()
    private val aspectRatios = mutableMapOf<String, Float>()

    /** The photo being shown by the viewer. Its tile is left empty, as if it had been picked up. */
    public var hiddenMediaId: String? by mutableStateOf(null)

    /** Where the tile of [mediaId] is within the window, or `null` if it is not on screen. */
    public fun boundsOf(mediaId: String): Rect? {
        val coordinates = tiles[mediaId]?.coordinates?.takeIf { it.isAttached } ?: return null
        val bounds = Rect(coordinates.positionInRoot(), coordinates.size.toSize())
        val window = Rect(Offset.Zero, coordinates.findRootCoordinates().size.toSize())
        return bounds.takeIf { !it.isEmpty && it.overlaps(window) }
    }

    public fun thumbnailPathOf(mediaId: String): String? = tiles[mediaId]?.thumbnailPath

    /** Width divided by height of the photo as displayed, once its thumbnail has loaded. */
    public fun aspectRatioOf(mediaId: String): Float? = aspectRatios[mediaId]

    internal fun recordImageSize(mediaId: String, size: Size) {
        if (size.width > 0f && size.height > 0f) aspectRatios[mediaId] = size.width / size.height
    }

    internal fun place(mediaId: String, thumbnailPath: String?, coordinates: LayoutCoordinates) {
        tiles[mediaId] = Tile(thumbnailPath, coordinates)
    }

    internal fun remove(mediaId: String, coordinates: LayoutCoordinates?) {
        // The same photo may already have been placed again by another screen.
        if (tiles[mediaId]?.coordinates === coordinates) tiles.remove(mediaId)
    }

    private class Tile(val thumbnailPath: String?, val coordinates: LayoutCoordinates)
}

public val LocalPhotxMediaOrigins: ProvidableCompositionLocal<PhotxMediaOrigins?> = staticCompositionLocalOf { null }

internal fun Modifier.photxMediaOrigin(origins: PhotxMediaOrigins?, mediaId: String, thumbnailPath: String?): Modifier =
    if (origins == null) this else this then MediaOriginElement(origins, mediaId, thumbnailPath)

private data class MediaOriginElement(
    private val origins: PhotxMediaOrigins,
    private val mediaId: String,
    private val thumbnailPath: String?
) : ModifierNodeElement<MediaOriginNode>() {
    override fun create(): MediaOriginNode = MediaOriginNode(origins, mediaId, thumbnailPath)

    override fun update(node: MediaOriginNode) {
        node.update(origins, mediaId, thumbnailPath)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "photxMediaOrigin"
        properties["mediaId"] = mediaId
    }
}

private class MediaOriginNode(
    private var origins: PhotxMediaOrigins,
    private var mediaId: String,
    private var thumbnailPath: String?
) : Modifier.Node(),
    LayoutAwareModifierNode,
    DrawModifierNode {
    private var coordinates: LayoutCoordinates? = null

    fun update(origins: PhotxMediaOrigins, mediaId: String, thumbnailPath: String?) {
        this.origins.remove(this.mediaId, coordinates)
        this.origins = origins
        this.mediaId = mediaId
        this.thumbnailPath = thumbnailPath
        coordinates?.let { origins.place(mediaId, thumbnailPath, it) }
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        this.coordinates = coordinates
        origins.place(mediaId, thumbnailPath, coordinates)
    }

    override fun onDetach() {
        origins.remove(mediaId, coordinates)
        coordinates = null
    }

    override fun ContentDrawScope.draw() {
        if (origins.hiddenMediaId != mediaId) drawContent()
    }
}
