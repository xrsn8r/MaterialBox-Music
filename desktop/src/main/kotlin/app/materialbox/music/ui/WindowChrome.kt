package app.materialbox.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import java.awt.Cursor
import java.awt.Frame
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit

/**
 * The window has no system frame (the app reaches to the top of the window); this supplies what the
 * frame did: dragging, double-click to maximise, the three buttons and resizable edges.
 */
class WindowChrome(val window: Frame, val state: WindowState, val onClose: () -> Unit, val onMini: () -> Unit = {}) {
    val maximized get() = state.placement == WindowPlacement.Maximized

    fun toggleMaximized() {
        if (maximized) state.placement = WindowPlacement.Floating
        else {
            // Without a frame, "maximised" would cover the taskbar; keep to the usable screen area.
            val gc = window.graphicsConfiguration
            val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
            val b = gc.bounds
            window.maximizedBounds = Rectangle(insets.left, insets.top, b.width - insets.left - insets.right, b.height - insets.top - insets.bottom)
            state.placement = WindowPlacement.Maximized
        }
    }

    fun minimize() { state.isMinimized = true }

    /**
     * Windows' drag-to-snap, which a frameless window doesn't get: let go at the top of the screen
     * to maximise, or at the left or right edge to fill that half.
     */
    fun snapAt(mouse: Point) {
        val gc = window.graphicsConfiguration
        val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
        val b = gc.bounds
        val area = Rectangle(b.x + insets.left, b.y + insets.top, b.width - insets.left - insets.right, b.height - insets.top - insets.bottom)
        val edge = 6
        when {
            mouse.y <= area.y + edge -> if (!maximized) toggleMaximized()
            mouse.x <= area.x + edge -> window.setBounds(area.x, area.y, area.width / 2, area.height)
            mouse.x >= area.x + area.width - edge -> window.setBounds(area.x + area.width - area.width / 2, area.y, area.width / 2, area.height)
        }
    }
}

val LocalWindowChrome = staticCompositionLocalOf<WindowChrome?> { null }

/** Drag to move the window, double-click to maximise or restore. For the title bar area. */
fun Modifier.windowDrag(chrome: WindowChrome?): Modifier = if (chrome == null) this else this
    .pointerInput(chrome) { detectTapGestures(onDoubleTap = { chrome.toggleMaximized() }) }
    .pointerInput(chrome) {
        var grab = Point(); var start = Point()
        detectDragGestures(
            onDragStart = {
                val mouse = MouseInfo.getPointerInfo().location
                if (chrome.maximized) {
                    // Pull a maximised window out under the cursor, keeping the same relative spot.
                    val ratio = (mouse.x - chrome.window.x).toFloat() / chrome.window.width
                    chrome.state.placement = WindowPlacement.Floating
                    val w = chrome.window.width
                    chrome.window.setLocation(mouse.x - (w * ratio).toInt(), mouse.y - 20)
                }
                grab = mouse; start = chrome.window.location
            },
            onDrag = { change, _ ->
                change.consume()
                val m = MouseInfo.getPointerInfo().location
                chrome.window.setLocation(start.x + m.x - grab.x, start.y + m.y - grab.y)
            },
            onDragEnd = { chrome.snapAt(MouseInfo.getPointerInfo().location) },
        )
    }

/** Minimise, maximise/restore and close, Windows-style (close turns red on hover). */
@Composable
fun WindowButtons(chrome: WindowChrome, modifier: Modifier = Modifier, /** White, on the dark player page. */ light: Boolean = false) {
    Row(modifier.height(40.dp)) {
        CaptionButton(Icons.Rounded.PictureInPictureAlt, "Mini player", light = light, onClick = chrome.onMini)
        CaptionButton(Icons.Rounded.Remove, "Minimise", light = light, onClick = chrome::minimize)
        CaptionButton(if (chrome.maximized) Icons.Rounded.FilterNone else Icons.Rounded.CropSquare, if (chrome.maximized) "Restore" else "Maximise", light = light, onClick = chrome::toggleMaximized)
        CaptionButton(Icons.Rounded.Close, "Close", close = true, light = light, onClick = chrome.onClose)
    }
}

@Composable
private fun CaptionButton(icon: ImageVector, label: String, close: Boolean = false, light: Boolean = false, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        hovered && close -> Color(0xFFC42B1C)
        hovered -> (if (light) Color.White else MaterialTheme.colorScheme.onSurface).copy(alpha = 0.08f)
        else -> Color.Transparent
    }
    Box(
        Modifier.width(46.dp).fillMaxHeight().background(bg).hoverable(interaction).clickable(interaction, null, onClick = onClick),
        Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(16.dp), tint = if (light || hovered && close) Color.White else MaterialTheme.colorScheme.onSurface)
    }
}

private enum class Edge(val cursor: Int, val left: Boolean = false, val right: Boolean = false, val top: Boolean = false, val bottom: Boolean = false) {
    N(Cursor.N_RESIZE_CURSOR, top = true), S(Cursor.S_RESIZE_CURSOR, bottom = true),
    W(Cursor.W_RESIZE_CURSOR, left = true), E(Cursor.E_RESIZE_CURSOR, right = true),
    NW(Cursor.NW_RESIZE_CURSOR, left = true, top = true), NE(Cursor.NE_RESIZE_CURSOR, right = true, top = true),
    SW(Cursor.SW_RESIZE_CURSOR, left = true, bottom = true), SE(Cursor.SE_RESIZE_CURSOR, right = true, bottom = true),
}

/** Thin invisible strips along the window's edges that resize it (hidden while maximised). */
@Composable
fun BoxScope.ResizeEdges(chrome: WindowChrome) {
    if (chrome.maximized) return
    val t = 5.dp
    val corner = 12.dp
    @Composable
    fun edge(e: Edge, m: Modifier) = Box(
        m.pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(e.cursor)))
            .pointerInput(e) {
                var grab = Point(); var start = Rectangle()
                detectDragGestures(
                    onDragStart = { grab = MouseInfo.getPointerInfo().location; start = chrome.window.bounds },
                    onDrag = { change, _ ->
                        change.consume()
                        val m2 = MouseInfo.getPointerInfo().location
                        val dx = m2.x - grab.x; val dy = m2.y - grab.y
                        val min = chrome.window.minimumSize
                        var x = start.x; var y = start.y; var w = start.width; var h = start.height
                        if (e.right) w = maxOf(min.width, start.width + dx)
                        if (e.bottom) h = maxOf(min.height, start.height + dy)
                        if (e.left) { w = maxOf(min.width, start.width - dx); x = start.x + start.width - w }
                        if (e.top) { h = maxOf(min.height, start.height - dy); y = start.y + start.height - h }
                        chrome.window.setBounds(x, y, w, h)
                    },
                )
            },
    )
    edge(Edge.N, Modifier.align(Alignment.TopCenter).fillMaxWidth().height(t))
    edge(Edge.S, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(t))
    edge(Edge.W, Modifier.align(Alignment.CenterStart).fillMaxHeight().width(t))
    edge(Edge.E, Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(t))
    edge(Edge.NW, Modifier.align(Alignment.TopStart).size(corner))
    edge(Edge.NE, Modifier.align(Alignment.TopEnd).size(corner))
    edge(Edge.SW, Modifier.align(Alignment.BottomStart).size(corner))
    edge(Edge.SE, Modifier.align(Alignment.BottomEnd).size(corner))
}
