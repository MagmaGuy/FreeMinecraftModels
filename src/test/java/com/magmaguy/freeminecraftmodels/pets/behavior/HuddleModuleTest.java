package com.magmaguy.freeminecraftmodels.pets.behavior;

import com.magmaguy.magmacore.shaded.luaj.vm2.Globals;
import com.magmaguy.magmacore.shaded.luaj.vm2.LuaValue;
import com.magmaguy.magmacore.shaded.luaj.vm2.lib.jse.JsePlatform;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The shipped huddle module, run as Lua for one pet at night whose spot is at x 0.5: that it comes to rest. Each
 * steer_onto takes it 0.05 blocks toward its spot, a slow walk's step, unless the test's own steer says otherwise.
 * run(ticks) runs the behavior as the Mind does: can_start until it starts, then can_continue and tick.
 */
class HuddleModuleTest {
    private static final String PRELUDE = """
            ai = { controls = { move = 'move', look = 'look' },
                   module = function(m) return m end, behavior = function(b) return b end }
            local module = load(MODULE, 'huddle.lua')()
            local behavior = module.behaviors[1]
            local memory = {}
            spot = { world = 'w', x = 0.5, y = 64, z = 0.5 }
            steers, stops, asked = 0, 0, 0
            pet = { wild = true, settled = true, night = true, snowing = false, species = { speed = 1 },
                    position = { world = 'w', x = 6.5, y = 64, z = 0.5 } }
            function at(x) pet.position = { world = 'w', x = x, y = 64, z = 0.5 } end
            function away() return math.abs(pet.position.x - spot.x) end
            function step(to)
                local x = pet.position.x
                at(math.abs(to.x - x) <= 0.05 and to.x or x + (to.x > x and 0.05 or -0.05))
            end
            function pet:huddle_spot()
                asked = asked + 1
                return spot and { world = 'w', x = spot.x, y = spot.y, z = spot.z }
            end
            function pet:steer_onto(to) steers = steers + 1; step(to); return true end
            function pet:stop() stops = stops + 1 end
            local c = { tick = 0, settings = module.settings, pet = pet, memory = {
                get = function(_, key) return memory[key] end,
                set = function(_, key, value) memory[key] = value end,
                forget = function(_, key) memory[key] = nil end } }
            local running = false
            function run(ticks)
                for _ = 1, ticks do
                    c.tick = c.tick + 1
                    if not running then
                        if behavior.can_start(c) then behavior.start(c); running = true end
                    elseif behavior.can_continue(c) then behavior.tick(c)
                    else behavior.stop(c); running = false end
                end
                return steers
            end
            """;

    /** Runs a scenario after the prelude; it returns a number. */
    private static double scenario(String lua) throws IOException {
        Globals globals = JsePlatform.standardGlobals();
        try (InputStream stream = HuddleModuleTest.class.getResourceAsStream("/pet_behaviors/huddle.lua")) {
            globals.set("MODULE", LuaValue.valueOf(new String(stream.readAllBytes(), StandardCharsets.UTF_8)));
        }
        return globals.load(PRELUDE + lua, "huddle-test").call().todouble();
    }

    @Test
    void itWalksOntoItsSpotAndThenStandsStill() throws IOException {
        assertTrue(scenario("run(400) return away()") <= 0.2D, "6 blocks at a twentieth a tick: there in 120 ticks");
        // Once it stands, a minute passes without one more step. It used to step every tick, onto a spot that
        // moved every few seconds.
        assertEquals(0D, scenario("local walked = run(400) return run(1200) - walked"));
        assertEquals(1D, scenario("run(1600) return stops"), "it stops once, as it arrives");
        assertTrue(scenario("run(1600) return asked") >= 30D, "and keeps its spot by asking for it every 2 seconds");
    }

    @Test
    void aNudgeLeavesItStandingAndAShoveSendsItBackToItsSpot() throws IOException {
        // A neighbour's push, most of a block: it stays where that left it.
        assertEquals(0D, scenario("local walked = run(400) at(pet.position.x + 0.8) return run(400) - walked"));
        assertEquals(0.8D, scenario("run(400) local on = pet.position.x at(on + 0.8) run(400) return pet.position.x - on"),
                1.0E-9D);
        // A player barging through, 3 blocks: it walks back onto its spot, and stands again.
        assertTrue(scenario("run(400) at(pet.position.x + 3) run(400) return away()") <= 0.2D);
        assertEquals(0D, scenario("run(400) at(pet.position.x + 3) local back = run(400) return run(1200) - back"));
    }

    @Test
    void aPetThatKeepsGettingKnockedBackSettlesWhereItIs() throws IOException {
        // Every time it comes within half a block of its spot something knocks it a block back, as two penguins
        // after overlapping spots did to each other for as long as the night lasted.
        String bounced = """
                function pet:steer_onto(to)
                    steers = steers + 1
                    step(to)
                    if away() < 0.5 then at(spot.x + 1) end
                    return true
                end
                """;
        double walked = scenario(bounced + "return run(400)");
        // Its walk in, 110 steps, and then the 5 seconds it gives itself to get nearer than it has been.
        assertTrue(walked <= 230D, "it gave up after " + walked + " steps");
        assertEquals(0D, scenario(bounced + "local walked = run(400) return run(1200) - walked"), "and stands");
        assertTrue(scenario(bounced + "run(1600) return away()") <= 1D, "a block from its spot at most");
    }

    @Test
    void aPetWithItsWayBlockedSettlesWhereItIs() throws IOException {
        // A wall 2 blocks short of its spot.
        String walled = """
                function pet:steer_onto(to)
                    steers = steers + 1
                    if away() > 2 then step(to) end
                    return true
                end
                """;
        assertEquals(0D, scenario(walled + "local walked = run(400) return run(1200) - walked"));
        assertEquals(2D, scenario(walled + "run(1600) return away()"), 0.05D);
    }

    @Test
    void itWalksToASpotTheHuddleMovedAndLeavesWhenItHasNone() throws IOException {
        // The huddle closed up: its spot is a block further in.
        assertTrue(scenario("run(400) spot.x = spot.x - 1 run(400) return away()") <= 0.2D);
        // A spot that moved a hair, as a wider body joining can move it, is not worth a step.
        assertEquals(0D, scenario("local walked = run(400) spot.x = spot.x + 0.2 return run(400) - walked"));
        // No spot any more (too few of them left): the behavior ends, with its one stop on arrival and one at the end.
        assertEquals(2D, scenario("run(400) spot = nil run(100) return stops"));
    }
}
