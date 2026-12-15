package nz.corefocus.firewall.game

import kotlin.math.abs
import kotlin.random.Random

/**
 * Space Flight: a small ship, held up by thrust, threading gaps between rocks.
 *
 * Like the Tetris engine it is a real game with no knowledge of the vault, and
 * pure Kotlin with an injectable [random] so it is tested off-device.
 *
 * The world is 100 units wide and 100 tall, y growing downward. The ship sits
 * at a fixed x and only moves vertically; the rocks come to it.
 */
class SpaceFlightEngine(
    private val random: Random = Random.Default,
) {

    /** A pair of rocks, one from the ceiling and one from the floor, with a gap between. */
    data class Rock(val x: Float, val gapCentre: Float, val gapHeight: Float) {
        val gapTop: Float get() = gapCentre - gapHeight / 2f
        val gapBottom: Float get() = gapCentre + gapHeight / 2f
    }

    data class Snapshot(
        val shipY: Float,
        val shipVelocity: Float,
        val rocks: List<Rock>,
        val score: Int,
        val isCrashed: Boolean,
        val thrusting: Boolean,
    )

    var score: Int = 0
        private set
    var isCrashed: Boolean = false
        private set

    /** Held down by the player: true while a finger is on the screen. */
    var thrusting: Boolean = false

    private var shipY = WORLD_HEIGHT / 2f
    private var shipVelocity = 0f
    private val rocks = ArrayDeque<Rock>()

    /** Rocks drift faster as the score climbs, up to a ceiling the gaps stay reachable at. */
    val speed: Float
        get() = (START_SPEED + score * SPEED_PER_POINT).coerceAtMost(MAX_SPEED)

    init {
        reset()
    }

    fun snapshot(): Snapshot = Snapshot(
        shipY = shipY,
        shipVelocity = shipVelocity,
        rocks = rocks.toList(),
        score = score,
        isCrashed = isCrashed,
        thrusting = thrusting,
    )

    fun reset() {
        score = 0
        isCrashed = false
        thrusting = false
        shipY = WORLD_HEIGHT / 2f
        shipVelocity = 0f
        rocks.clear()

        // The first rock starts well off to the right, so a new game opens
        // with clear space and a moment to find the controls.
        var x = WORLD_WIDTH + FIRST_ROCK_LEAD
        var centre = WORLD_HEIGHT / 2f
        repeat(ROCKS_AHEAD) {
            centre = nextGapCentre(centre)
            rocks.addLast(Rock(x, centre, gapHeightFor(it)))
            x += ROCK_SPACING
        }
    }

    /**
     * Advances the world. [dtSeconds] is clamped: after a pause the frame clock
     * can hand over a whole second at once, and an unclamped step that size
     * would carry the ship clean through a rock without ever touching it.
     */
    fun tick(dtSeconds: Float) {
        if (isCrashed) return
        val dt = dtSeconds.coerceIn(0f, MAX_STEP)

        val acceleration = if (thrusting) -THRUST else GRAVITY
        shipVelocity = (shipVelocity + acceleration * dt).coerceIn(-MAX_VELOCITY, MAX_VELOCITY)
        shipY += shipVelocity * dt

        val travel = speed * dt
        for (i in rocks.indices) {
            val rock = rocks[i]
            val moved = rock.copy(x = rock.x - travel)
            // Scored the moment the rock's trailing edge clears the ship.
            if (rock.x + ROCK_WIDTH >= SHIP_X - SHIP_RADIUS && moved.x + ROCK_WIDTH < SHIP_X - SHIP_RADIUS) {
                score++
            }
            rocks[i] = moved
        }

        // Recycle: drop what has left the screen, and keep the run topped up.
        while (rocks.isNotEmpty() && rocks.first().x + ROCK_WIDTH < 0f) rocks.removeFirst()
        while (rocks.size < ROCKS_AHEAD) {
            val last = rocks.last()
            rocks.addLast(
                Rock(
                    x = last.x + ROCK_SPACING,
                    gapCentre = nextGapCentre(last.gapCentre),
                    gapHeight = gapHeightFor(score + rocks.size),
                ),
            )
        }

        if (collides()) {
            isCrashed = true
            thrusting = false
        }
    }

    private fun collides(): Boolean {
        if (shipY - SHIP_RADIUS < 0f || shipY + SHIP_RADIUS > WORLD_HEIGHT) return true
        return rocks.any { rock ->
            val overlapsX = SHIP_X + SHIP_RADIUS > rock.x && SHIP_X - SHIP_RADIUS < rock.x + ROCK_WIDTH
            overlapsX && (shipY - SHIP_RADIUS < rock.gapTop || shipY + SHIP_RADIUS > rock.gapBottom)
        }
    }

    /**
     * Where the next gap goes. Bounded twice: it stays clear of the ceiling and
     * floor, and it never moves further from the last gap than the ship can
     * climb or fall in the time between two rocks. Without the second bound
     * the generator will eventually deal a pair nobody could fly, and the game
     * ends for reasons that are not the player's fault.
     */
    private fun nextGapCentre(previous: Float): Float {
        val shift = (random.nextFloat() * 2f - 1f) * MAX_GAP_SHIFT
        return (previous + shift).coerceIn(GAP_MARGIN, WORLD_HEIGHT - GAP_MARGIN)
    }

    /** Gaps tighten as the run goes on, down to a floor that still fits the ship. */
    private fun gapHeightFor(rockNumber: Int): Float =
        (START_GAP - rockNumber * GAP_SHRINK).coerceAtLeast(MIN_GAP)

    companion object {
        const val WORLD_WIDTH = 100f
        const val WORLD_HEIGHT = 100f

        const val SHIP_X = 18f
        const val SHIP_RADIUS = 2.5f

        const val ROCK_WIDTH = 9f
        const val ROCK_SPACING = 50f
        const val ROCKS_AHEAD = 4
        const val FIRST_ROCK_LEAD = 30f

        const val GRAVITY = 110f
        const val THRUST = 150f
        const val MAX_VELOCITY = 55f

        const val START_SPEED = 30f
        const val SPEED_PER_POINT = 0.5f
        const val MAX_SPEED = 52f

        const val START_GAP = 34f
        const val GAP_SHRINK = 0.25f
        const val MIN_GAP = 22f
        const val GAP_MARGIN = 22f
        const val MAX_GAP_SHIFT = 26f

        const val MAX_STEP = 1f / 20f
    }
}
