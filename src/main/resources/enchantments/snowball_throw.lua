-- ═══════════════════════════════════════════════════════════════
-- Snowball Throw — Santa Hat
-- While worn: a trail of snowflakes and red sparks at the feet.
-- Punch the air with an empty hand (or right-click a plain block)
-- to throw a snowball: a puff of snow, a light shove and a short
-- slow. It deals no damage. Elites shrug most of it off and custom
-- bosses ignore it.
-- ═══════════════════════════════════════════════════════════════

--------------------------------------------------------------
-- SETTINGS — tweak these to taste
--------------------------------------------------------------
local COOLDOWN_TICKS        = 20            -- 1 s between throws
local COOLDOWN_MESSAGE      = "&7Snowball ready in &f%.1fs"

-- Flight
local SPEED                 = 1.6           -- blocks per tick
local RANGE                 = 24            -- blocks
local FLIGHT_TICKS          = 20

-- Impact on a mob
local PUSH                  = 0.45          -- horizontal shove
local PUSH_UP               = 0.15
local SLOW_TICKS            = 20            -- 1 s
local SLOW_AMPLIFIER        = 0             -- Slowness I
-- Elites take this share of the shove and half the slow; custom bosses take none
local ELITE_PUSH_FACTOR     = 0.3

-- Sounds
local THROW_SOUND           = "ENTITY_SNOWBALL_THROW"
local HIT_SOUND             = "BLOCK_SNOW_BREAK"

-- Trail while worn
local TRAIL_INTERVAL        = 3             -- ticks between puffs
local TRAIL_PARTICLE        = "SNOWFLAKE"
local TRAIL_ACCENT          = "CRIMSON_SPORE"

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

local function cooldown_ready(context, key, ticks, message)
  if context.cooldowns:local_ready(key) then
    context.cooldowns:set_local(ticks, key)
    return true
  end
  context.player:show_action_bar(string.format(message, context.cooldowns:local_remaining(key) / 20), 20)
  return false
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
    if not player or not cooldown_ready(context, "throw", COOLDOWN_TICKS, COOLDOWN_MESSAGE) then return end
    local eye = player:get_eye_location()
    local dir = player:get_look_direction()
    local start = { x = eye.x + dir.x * 0.6, y = eye.y + dir.y * 0.6 - 0.1, z = eye.z + dir.z * 0.6 }
    context.world:play_sound(THROW_SOUND, eye.x, eye.y, eye.z, 0.6, 0.5)

    context.action:launch_projectile(start, dir, SPEED, RANGE, FLIGHT_TICKS, function(target, impact)
      context.world:spawn_particle("ITEM_SNOWBALL", impact.x, impact.y, impact.z, 10, 0.2, 0.2, 0.2, 0.08)
      context.world:spawn_particle("SNOWFLAKE", impact.x, impact.y, impact.z, 6, 0.3, 0.3, 0.3, 0.02)
      context.world:play_sound(HIT_SOUND, impact.x, impact.y, impact.z, 0.8, 1.2)
      if not target or target.is_custom_boss or not target:can_receive_hostile_effect(player.uuid)
          or not em.location.can_build(player, target.current_location) then return end
      local push, slow = PUSH, SLOW_TICKS
      if target.is_elite then
        push, slow = PUSH * ELITE_PUSH_FACTOR, math.floor(SLOW_TICKS / 2)
      end
      local flat = math.sqrt(dir.x * dir.x + dir.z * dir.z)
      if flat > 0.001 then target:push(dir.x / flat * push, PUSH_UP * (push / PUSH), dir.z / flat * push) end
      if slow > 0 then context.action:temporary_potion(target.uuid, "SLOWNESS", slow, SLOW_AMPLIFIER) end
    end, function(at)
      context.world:spawn_particle("ITEM_SNOWBALL", at.x, at.y, at.z, 1, 0, 0, 0, 0)
    end, true)
  end,
}
