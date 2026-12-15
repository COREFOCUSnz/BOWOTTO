package nz.corefocus.firewall

import nz.corefocus.firewall.game.SpaceFlightEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/**
 * Space Flight has to hold up as a game for the same reason Blockfall does: a
 * decoy that falls over the moment someone plays it is what gets an app looked
 * at closely.
 */
class SpaceFlightEngineTest {

    private val step = 1f / 60f

    @Test
    fun `the ship falls when left alone and climbs under thrust`() {
        val falling = SpaceFlightEngine(Random(1))
        val start = falling.snapshot().shipY
        repeat(10) { falling.tick(step) }
        assertTrue("gravity did nothing", falling.snapshot().shipY > start)

        val climbing = SpaceFlightEngine(Random(1))
        climbing.thrusting = true
        repeat(10) { climbing.tick(step) }
        assertTrue("thrust did nothing", climbing.snapshot().shipY < start)
    }

    @Test
    fun `hitting the floor or the ceiling ends the run`() {
        val floor = SpaceFlightEngine(Random(1))
        repeat(600) { floor.tick(step) }
        assertTrue("fell forever without crashing", floor.isCrashed)

        val ceiling = SpaceFlightEngine(Random(1))
        repeat(600) {
            ceiling.thrusting = true
            ceiling.tick(step)
        }
        assertTrue("climbed forever without crashing", ceiling.isCrashed)
    }

    /**
     * The generator's promise: no gap is ever dealt further from the last one
     * than the ship can travel between two rocks, and none sits against the
     * ceiling or the floor. Break this and the game eventually ends for
     * reasons that are not the player's fault.
     */
    @Test
    fun `every gap is reachable from the one before it`() {
        for (seed in 1..20) {
            val engine = SpaceFlightEngine(Random(seed))
            repeat(4000) {
                // Fly it perfectly so the run lasts long enough to see many rocks.
                autopilot(engine)
                engine.tick(step)

                val rocks = engine.snapshot().rocks
                rocks.forEach { rock ->
                    assertTrue("gap above the field", rock.gapTop >= 0f)
                    assertTrue("gap below the field", rock.gapBottom <= SpaceFlightEngine.WORLD_HEIGHT)
                    assertTrue("gap too small for the ship", rock.gapHeight >= SpaceFlightEngine.MIN_GAP)
                }
                // The list is always consecutive rocks, so every neighbouring
                // pair that ever exists passes through this check.
                rocks.zipWithNext().forEach { (a, b) ->
                    assertTrue(
                        "seed $seed dealt an unreachable pair: ${a.gapCentre} then ${b.gapCentre}",
                        abs(b.gapCentre - a.gapCentre) <= SpaceFlightEngine.MAX_GAP_SHIFT + 0.001f,
                    )
                }
            }
        }
    }

    /**
     * The strongest statement that the game is fair: a simple autopilot, doing
     * nothing a person could not, survives four minutes on every seed tried.
     */
    @Test
    fun `the game can actually be played`() {
        for (seed in 1..8) {
            val engine = SpaceFlightEngine(Random(seed))
            var elapsed = 0f
            while (!engine.isCrashed && elapsed < 240f) {
                autopilot(engine)
                engine.tick(step)
                elapsed += step
            }
            assertFalse("seed $seed crashed at ${elapsed}s with score ${engine.score}", engine.isCrashed)
            assertTrue("seed $seed barely scored: ${engine.score}", engine.score > 100)
        }
    }

    @Test
    fun `passing a rock scores exactly one point`() {
        val engine = SpaceFlightEngine(Random(3))
        var last = 0
        repeat(3000) {
            autopilot(engine)
            engine.tick(step)
            val now = engine.score
            assertTrue("score jumped by ${now - last}", now - last in 0..1)
            last = now
        }
        assertTrue(engine.score > 10)
    }

    /**
     * After a pause the frame clock can deliver a whole second at once. Taken
     * at face value that step would carry the ship straight through a rock.
     */
    @Test
    fun `a huge time step cannot tunnel through anything`() {
        val a = SpaceFlightEngine(Random(5))
        val b = SpaceFlightEngine(Random(5))
        a.tick(10f)
        b.tick(SpaceFlightEngine.MAX_STEP)
        assertEquals(b.snapshot().shipY, a.snapshot().shipY, 0.0001f)
        assertEquals(b.snapshot().rocks.first().x, a.snapshot().rocks.first().x, 0.0001f)
    }

    @Test
    fun `speed rises with the score but stops at the ceiling`() {
        val engine = SpaceFlightEngine(Random(2))
        val initial = engine.speed
        repeat(20_000) {
            autopilot(engine)
            engine.tick(step)
        }
        assertTrue(engine.speed > initial)
        assertTrue(engine.speed <= SpaceFlightEngine.MAX_SPEED)
    }

    @Test
    fun `reset gives a clean run`() {
        val engine = SpaceFlightEngine(Random(4))
        repeat(600) { engine.tick(step) }
        assertTrue(engine.isCrashed)

        engine.reset()
        assertFalse(engine.isCrashed)
        assertEquals(0, engine.score)
        assertEquals(SpaceFlightEngine.WORLD_HEIGHT / 2f, engine.snapshot().shipY, 0.0001f)
        // Open space to start in, not a rock in the face.
        assertTrue(engine.snapshot().rocks.first().x > SpaceFlightEngine.WORLD_WIDTH)
    }

    /** Aim at the middle of the next gap, leading a little by current velocity. */
    private fun autopilot(engine: SpaceFlightEngine) {
        val s = engine.snapshot()
        val next = s.rocks.first {
            it.x + SpaceFlightEngine.ROCK_WIDTH > SpaceFlightEngine.SHIP_X - SpaceFlightEngine.SHIP_RADIUS
        }
        engine.thrusting = s.shipY + s.shipVelocity * 0.18f > next.gapCentre
    }
}
