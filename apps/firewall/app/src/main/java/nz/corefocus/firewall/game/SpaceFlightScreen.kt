package nz.corefocus.firewall.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nz.corefocus.firewall.ui.Accent
import nz.corefocus.firewall.ui.Chalk
import nz.corefocus.firewall.ui.Ink
import nz.corefocus.firewall.ui.Muted
import nz.corefocus.firewall.ui.Panel
import nz.corefocus.firewall.ui.PanelEdge
import kotlin.random.Random

private val RockColour = Color(0xFF3A4556)
private val RockEdge = Color(0xFF566376)
private val ShipColour = Color(0xFFE7ECF3)
private val FlameColour = Color(0xFFFFB74D)

/**
 * The Space Flight decoy. Hold anywhere on the field to burn the engine,
 * let go to fall, and thread the gaps.
 *
 * The way in is the same as the other decoy: long-press the small gold chip in
 * the footer. It sits outside the play field on purpose, so no amount of
 * frantic tapping during a game can open the pad by accident.
 */
@Composable
fun SpaceFlightScreen(onSecretItem: () -> Unit) {
    val engine = remember { SpaceFlightEngine() }
    var snapshot by remember { mutableStateOf(engine.snapshot()) }
    var started by remember { mutableStateOf(false) }
    var best by remember { mutableIntStateOf(0) }

    // One loop for the life of the screen. Frame time comes from the display,
    // and the engine clamps a long gap itself, so a pause cannot tunnel the
    // ship through a rock.
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (last != 0L && started && !engine.isCrashed) {
                    engine.tick((now - last) / 1_000_000_000f)
                    if (engine.score > best) best = engine.score
                    snapshot = engine.snapshot()
                }
                last = now
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Ink)
            .safeDrawingPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Text(
                text = "SPACE FLIGHT",
                color = Chalk,
                fontSize = 20.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 3.sp,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = snapshot.score.toString(),
                color = Accent,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
            )
        }
        Spacer(Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(Panel)
                .border(1.dp, PanelEdge, RoundedCornerShape(6.dp))
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown()
                        when {
                            engine.isCrashed -> {
                                engine.reset()
                                snapshot = engine.snapshot()
                                started = false
                            }
                            !started -> started = true
                        }
                        engine.thrusting = started
                        waitForUpOrCancellation()
                        engine.thrusting = false
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Field(snapshot)

            when {
                snapshot.isCrashed -> Banner("CRASHED", "Tap to fly again")
                !started -> Banner("READY", "Hold to burn. Let go to fall.")
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SecretChip(onSecretItem)
            Spacer(Modifier.weight(1f))
            Text("BEST  $best", color = Muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace, letterSpacing = 2.sp)
        }
    }
}

@Composable
private fun Banner(title: String, hint: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, color = Chalk, fontSize = 20.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace, letterSpacing = 4.sp)
        Spacer(Modifier.height(6.dp))
        Text(hint, color = Muted, fontSize = 12.sp)
    }
}

/** The stars never move with the rocks; fixed points are enough to read as depth. */
private val Stars: List<Pair<Float, Float>> = Random(7).let { r -> List(40) { r.nextFloat() to r.nextFloat() } }

@Composable
private fun Field(snapshot: SpaceFlightEngine.Snapshot) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        // World units to pixels. The world is square; the field is not, so each
        // axis scales on its own and the ship is drawn from the smaller one to
        // stay round.
        val sx = size.width / SpaceFlightEngine.WORLD_WIDTH
        val sy = size.height / SpaceFlightEngine.WORLD_HEIGHT

        Stars.forEach { (x, y) ->
            drawCircle(Color(0x66E7ECF3), radius = 1.5f, center = Offset(x * size.width, y * size.height))
        }

        val corner = CornerRadius(6f, 6f)
        snapshot.rocks.forEach { rock ->
            val left = rock.x * sx
            val width = SpaceFlightEngine.ROCK_WIDTH * sx
            val gapTop = rock.gapTop * sy
            val gapBottom = rock.gapBottom * sy

            drawRoundRect(RockColour, Offset(left, -corner.y), Size(width, gapTop + corner.y), corner)
            drawRoundRect(RockColour, Offset(left, gapBottom), Size(width, size.height - gapBottom + corner.y), corner)
            // A lighter lip on the faces the ship has to clear.
            drawRect(RockEdge, Offset(left, gapTop - 3f), Size(width, 3f))
            drawRect(RockEdge, Offset(left, gapBottom), Size(width, 3f))
        }

        val cx = SpaceFlightEngine.SHIP_X * sx
        val cy = snapshot.shipY * sy
        val r = SpaceFlightEngine.SHIP_RADIUS * minOf(sx, sy) * 1.6f

        if (snapshot.thrusting && !snapshot.isCrashed) {
            val flame = Path().apply {
                moveTo(cx - r * 0.9f, cy - r * 0.35f)
                lineTo(cx - r * 2.0f, cy)
                lineTo(cx - r * 0.9f, cy + r * 0.35f)
                close()
            }
            drawPath(flame, FlameColour)
        }

        val ship = Path().apply {
            moveTo(cx + r * 1.2f, cy)
            lineTo(cx - r * 0.9f, cy - r * 0.8f)
            lineTo(cx - r * 0.5f, cy)
            lineTo(cx - r * 0.9f, cy + r * 0.8f)
            close()
        }
        drawPath(ship, if (snapshot.isCrashed) Color(0xFFE5736B) else ShipColour)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SecretChip(onTrigger: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(14.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(0xFFC8A43C))
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                    onLongClick = onTrigger,
                ),
        )
        Spacer(Modifier.width(6.dp))
        Text("v1.0", color = Muted, fontSize = 9.sp)
    }
}
