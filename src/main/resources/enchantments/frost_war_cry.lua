-- ═══════════════════════════════════════════════════════════════
-- Frost War Cry — Santa War Helmet
-- While worn: a trail of snow and ash at the feet.
-- Punch the air with an empty hand (or right-click a plain block)
-- to roar: a ring of snow bursts outward, and hostile mobs nearby
-- are knocked back and slowed. It deals no damage. Elites are
-- barely moved and custom bosses ignore it.
-- ═══════════════════════════════════════════════════════════════

--------------------------------------------------------------
-- SETTINGS — tweak these to taste
--------------------------------------------------------------
local COOLDOWN_TICKS        = 400           -- 20 s between cries
local COOLDOWN_MESSAGE      = "&7War cry ready in &f%.0fs"

-- Effect on mobs
local RADIUS                = 6             -- blocks
local KNOCKBACK             = 1.1           -- horizontal shove at the centre, fading to half at the edge
local KNOCKUP               = 0.35
local SLOW_TICKS            = 60            -- 3 s
local SLOW_AMPLIFIER        = 1             -- Slowness II
-- Elites take this share of the shove and a weaker, shorter slow; custom bosses take none
local ELITE_PUSH_FACTOR     = 0.25
local ELITE_SLOW_TICKS      = 20
local ELITE_SLOW_AMPLIFIER  = 0

-- Ring
local RING_STEPS            = 4             -- rings drawn outward
local RING_INTERVAL         = 2             -- ticks between rings
local RING_POINTS           = 32

-- Sounds
local CRY_SOUND             = "ENTITY_RAVAGER_ROAR"
local FROST_SOUND           = "ENTITY_PLAYER_HURT_FREEZE"

-- Trail while worn
local TRAIL_INTERVAL        = 3
local TRAIL_PARTICLE        = "SNOWFLAKE"
local TRAIL_ACCENT          = "WHITE_ASH"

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
    if not context.cooldowns:local_ready("war_cry") then
      player:show_action_bar(string.format(COOLDOWN_MESSAGE,
        math.ceil(context.cooldowns:local_remaining("war_cry") / 20)), 20)
      return
    end
    context.cooldowns:set_local(COOLDOWN_TICKS, "war_cry")

    local at = player.current_location
    local ox, oy, oz = at.x, at.y, at.z
    context.world:play_sound(CRY_SOUND, ox, oy, oz, 1.0, 1.3)
    context.world:play_sound(FROST_SOUND, ox, oy, oz, 1.2, 0.7)
    context.world:spawn_particle("SNOWFLAKE", ox, oy + 1.6, oz, 30, 0.4, 0.3, 0.4, 0.15)

    -- The ring of snow, drawn outward.
    for step = 1, RING_STEPS do
      context.scheduler:run_later((step - 1) * RING_INTERVAL, function()
        local radius = RADIUS * step / RING_STEPS
        for i = 0, RING_POINTS - 1 do
          local a = i * 2 * math.pi / RING_POINTS
          context.world:spawn_particle("SNOWFLAKE", ox + math.cos(a) * radius, oy + 0.3, oz + math.sin(a) * radius,
            2, 0.1, 0.1, 0.1, 0.02)
          if step == RING_STEPS then
            context.world:spawn_particle("CLOUD", ox + math.cos(a) * radius, oy + 0.2, oz + math.sin(a) * radius,
              1, 0.1, 0.05, 0.1, 0.01)
          end
        end
      end)
    end

    for _, ent in ipairs(context.world:get_nearby_entities(ox, oy, oz, RADIUS)) do
      if ent.uuid ~= player.uuid and ent.is_hostile and not ent.is_custom_boss
          and ent:can_receive_hostile_effect(player.uuid) and em.location.can_build(player, ent.current_location) then
        local el = ent.current_location
        local dx, dz = el.x - ox, el.z - oz
        local dist = math.sqrt(dx * dx + dz * dz)
        if dist <= RADIUS then
          local strength = KNOCKBACK * (1 - 0.5 * dist / RADIUS)
          local slow_ticks, slow_amplifier = SLOW_TICKS, SLOW_AMPLIFIER
          if ent.is_elite then
            strength = strength * ELITE_PUSH_FACTOR
            slow_ticks, slow_amplifier = ELITE_SLOW_TICKS, ELITE_SLOW_AMPLIFIER
          end
          if dist > 0.001 then
            ent:push(dx / dist * strength, KNOCKUP * strength / KNOCKBACK, dz / dist * strength)
          end
          context.action:temporary_potion(ent.uuid, "SLOWNESS", slow_ticks, slow_amplifier)
          context.world:spawn_particle("SNOWFLAKE", el.x, el.y + 1, el.z, 8, 0.3, 0.4, 0.3, 0.03)
        end
      end
    end
  end,
}
