-- ═══════════════════════════════════════════════════════════════
-- Reindeer Leap — Reindeer Antlers
-- While worn: a trail of golden sparkles at the feet.
-- Punch the air with an empty hand (or right-click a plain block)
-- while standing on the ground to leap up and forward, then drift
-- down slowly with a sparkle trail.
-- ═══════════════════════════════════════════════════════════════

--------------------------------------------------------------
-- SETTINGS — tweak these to taste
--------------------------------------------------------------
local COOLDOWN_TICKS        = 80            -- 4 s between leaps
local COOLDOWN_MESSAGE      = "&7Leap ready in &f%.1fs"
local GROUND_MESSAGE        = "&7Reindeer leap from the ground."

-- Launch
local FORWARD               = 0.9           -- horizontal speed along the look direction
local UP                    = 0.75          -- upward speed (about one block and a half)

-- Drift down
local SLOW_FALL_DELAY       = 8             -- ticks after the launch
local SLOW_FALL_TICKS       = 60            -- 3 s of Slow Falling
local SPARKLE_INTERVAL      = 2
local SPARKLE_PARTICLE      = "WAX_OFF"
local SPARKLE_ACCENT        = "END_ROD"

-- Sounds
local LEAP_SOUND            = "ENTITY_GOAT_LONG_JUMP"
local CHIME_SOUND           = "BLOCK_AMETHYST_BLOCK_CHIME"

-- Trail while worn
local TRAIL_INTERVAL        = 3
local TRAIL_PARTICLE        = "WAX_OFF"
local TRAIL_ACCENT          = "SNOWFLAKE"

--------------------------------------------------------------
-- HELPERS
--------------------------------------------------------------
local function walking_trail(context, particle, accent)
  local last
  context.scheduler:run_repeating(TRAIL_INTERVAL, TRAIL_INTERVAL, function()
    local player = context.player
    if not player then return end
    local at = player.current_location
    if last and ((at.x - last.x) ^ 2 + (at.z - last.z) ^ 2) > 0.004 then
      context.world:spawn_particle(particle, at.x, at.y + 0.1, at.z, 2, 0.15, 0.02, 0.15, 0.01)
      if accent and math.random() < 0.5 then
        context.world:spawn_particle(accent, at.x, at.y + 0.2, at.z, 1, 0.15, 0.05, 0.15, 0)
      end
    end
    last = { x = at.x, z = at.z }
  end)
end

--------------------------------------------------------------
-- SCRIPT
--------------------------------------------------------------
return {
  api_version = 1,

  on_equip = function(context)
    walking_trail(context, TRAIL_PARTICLE, TRAIL_ACCENT)
  end,

  on_empty_hand_click = function(context)
    local player = context.player
    if not player then return end
    -- Only from the ground, so a leap cannot be chained in the air or used to cancel a fall.
    if not player.is_on_ground then
      player:show_action_bar(GROUND_MESSAGE, 20)
      return
    end
    if not context.cooldowns:local_ready("leap") then
      player:show_action_bar(string.format(COOLDOWN_MESSAGE, context.cooldowns:local_remaining("leap") / 20), 20)
      return
    end
    context.cooldowns:set_local(COOLDOWN_TICKS, "leap")

    local dir = player:get_look_direction()
    local flat = math.sqrt(dir.x * dir.x + dir.z * dir.z)
    local fx, fz = 0, 0
    if flat > 0.001 then fx, fz = dir.x / flat * FORWARD, dir.z / flat * FORWARD end
    player:set_velocity(fx, UP, fz)

    local at = player.current_location
    context.world:play_sound(LEAP_SOUND, at.x, at.y, at.z, 1.0, 1.2)
    context.world:play_sound(CHIME_SOUND, at.x, at.y, at.z, 0.8, 1.6)
    context.world:spawn_particle("CLOUD", at.x, at.y + 0.1, at.z, 8, 0.3, 0.05, 0.3, 0.02)

    context.scheduler:run_later(SLOW_FALL_DELAY, function()
      if context.player then context.action:temporary_potion(player.uuid, "SLOW_FALLING", SLOW_FALL_TICKS, 0) end
    end)
    local ticks = 0
    local sparkle
    sparkle = context.scheduler:run_repeating(SPARKLE_INTERVAL, SPARKLE_INTERVAL, function()
      ticks = ticks + SPARKLE_INTERVAL
      local current = context.player
      if not current or ticks > SLOW_FALL_DELAY + SLOW_FALL_TICKS
          or (ticks > SLOW_FALL_DELAY and current.is_on_ground) then
        context.scheduler:cancel(sparkle)
        return
      end
      local here = current.current_location
      context.world:spawn_particle(SPARKLE_PARTICLE, here.x, here.y + 0.3, here.z, 3, 0.25, 0.2, 0.25, 0.02)
      context.world:spawn_particle(SPARKLE_ACCENT, here.x, here.y + 0.2, here.z, 1, 0.2, 0.1, 0.2, 0.01)
    end)
  end,
}
