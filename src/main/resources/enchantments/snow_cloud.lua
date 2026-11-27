-- ═══════════════════════════════════════════════════════════════
-- Snow Cloud — every Christmas hat
-- Double-tap sneak to turn a small snow cloud above your head on
-- or off. It is only for show. The choice is kept until you log
-- out, so it comes back when you put the hat on again.
-- ═══════════════════════════════════════════════════════════════

--------------------------------------------------------------
-- SETTINGS — tweak these to taste
--------------------------------------------------------------
local DOUBLE_TAP_TICKS      = 8             -- second sneak within 0.4 s
local ON_MESSAGE            = "&fSnow cloud &aon"
local OFF_MESSAGE           = "&fSnow cloud &7off"

-- Cloud
local INTERVAL              = 4             -- ticks between puffs
local HEIGHT                = 1.0           -- blocks above the head
local CLOUD_PARTICLE        = "CLOUD"
local SNOW_PARTICLE         = "SNOWFLAKE"

-- The on/off choice lives in this cooldown for as long as the player stays online.
local ON_KEY                = "cloud_on"
local ON_TICKS              = 2147483647

--------------------------------------------------------------
-- SCRIPT
--------------------------------------------------------------
return {
  api_version = 1,

  -- While the hat is worn, draw the cloud whenever it is switched on.
  on_equip = function(context)
    context.scheduler:run_repeating(INTERVAL, INTERVAL, function()
      if context.cooldowns:local_ready(ON_KEY) then return end
      local player = context.player
      if not player then return end
      local eye = player:get_eye_location()
      local y = eye.y + HEIGHT
      context.world:spawn_particle(CLOUD_PARTICLE, eye.x, y, eye.z, 3, 0.3, 0.05, 0.3, 0)
      context.world:spawn_particle(SNOW_PARTICLE, eye.x, y - 0.2, eye.z, 2, 0.25, 0.1, 0.25, 0.01)
    end)
  end,

  on_sneak = function(context)
    local player = context.player
    if not player then return end
    if context.cooldowns:local_ready("tap") then
      context.cooldowns:set_local(DOUBLE_TAP_TICKS, "tap")
      return
    end
    context.cooldowns:set_local(0, "tap")
    if context.cooldowns:local_ready(ON_KEY) then
      context.cooldowns:set_local(ON_TICKS, ON_KEY)
      player:show_action_bar(ON_MESSAGE, 30)
    else
      context.cooldowns:set_local(0, ON_KEY)
      player:show_action_bar(OFF_MESSAGE, 30)
    end
  end,
}
