-- At night or in falling snow, pets of one kind gather into a tight huddle against the cold, as emperor penguins do.
-- Once at least min_group of them, itself included, are within radius blocks, they form a huddle where the group
-- stands: a spot in its middle and rings of spots round it, each spot for one pet. Each walks to its own spot and
-- stands still on it. The middle stays where it was when the huddle formed, so nobody keeps after anybody. A pet that
-- stops getting nearer its spot, with a wall or a crowd in its way, settles where it has got to. Standing, it takes a
-- nudge without a step; pushed a block off its place, it walks back. On a slope, or beside a drop or water, the huddle
-- keeps to spots on its own level. Its members do not push one another. Wild pets huddle with wild ones, owned pets
-- with their owner's other pets of the kind.

-- Within ARRIVED blocks of its spot it is on it. Standing, it stays until it is WAKE blocks from where it stood, or its
-- spot is MOVED blocks from where it was. Walking, it has PATIENCE ticks to get GAIN blocks nearer its spot than it
-- has been yet: the slowest walk, over the last block, makes that in a second or two.
local ARRIVED, WAKE, MOVED, GAIN, PATIENCE = 0.2, 1, 0.3, 0.1, 100

-- seconds in ticks: at least a second, and finite however large the setting.
local function seconds_ticks(seconds)
    return math.floor(math.min(math.max(20, seconds * 20), 2147483647))
end

-- Whether the night or the snow calls for a huddle.
local function cold(c)
    local s = c.settings
    return (s.night and c.pet.night) or (s.snow and c.pet.snowing)
end

-- How far apart two points are over the ground.
local function across(a, b)
    local dx, dz = a.x - b.x, a.z - b.z
    return math.sqrt(dx * dx + dz * dz)
end

-- Its spot in the huddle, which also keeps the spot for it; nil when too few are near or the huddle has none for it.
local function spot(c)
    local s = c.settings
    return c.pet:huddle_spot(s.radius, s.min_group, math.max(0, s.ring))
end

-- It sets off for its spot, with PATIENCE ticks to get nearer.
local function set_off(c)
    c.memory:forget('huddle_place')
    c.memory:forget('huddle_nearest')
    c.memory:set('huddle_patience', c.tick + PATIENCE)
end

-- It stands still where it is.
local function settle(c)
    c.memory:set('huddle_place', c.pet.position)
    c.pet:stop()
end

return ai.module {
    id = 'fmm:pet/huddle', revision = 1,
    -- radius is how far off the others may be, in blocks (up to 32), and min_group how many must gather, itself
    -- included. ring is how far one ring of the huddle stands from the next and its neighbours from one another, in
    -- blocks (up to 8): never nearer than 1.2 times the widest body among them, so bodies do not overlap. night and
    -- snow choose what sets it off. It looks for the others every search_seconds, and asks for its spot again every 2
    -- seconds. speed sets its walk to its spot as in wander: 4 x speed x the species speed multiplies the body type's
    -- movement speed, never under a quarter of it. A slower walk takes a minute to cross a few blocks. wild and pets
    -- switch it on for wild and for owned pets.
    settings = { radius = 8, min_group = 3, ring = 1.0, night = true, snow = true, wild = true, pets = true,
                 search_seconds = 5, speed = 0.15 },
    memories = { huddle_spot = 'position', huddle_place = 'position', huddle_nearest = 'number',
                 huddle_patience = 'integer', huddle_next_search = 'integer', huddle_next_check = 'integer' },
    behaviors = {
        ai.behavior {
            -- Asked to start every 10 ticks: it looks for the others only every search_seconds anyway.
            id = 'fmm:pet/huddle', priority = 17, probe_interval = 10,
            controls = { ai.controls.move, ai.controls.look },
            can_start = function(c)
                local s = c.settings
                local allowed = s.pets
                if c.pet.wild then allowed = s.wild end
                if not allowed or not c.pet.settled or c.tick < (c.memory:get('huddle_next_search') or 0) then
                    return false
                end
                if not cold(c) then return false end
                c.memory:set('huddle_next_search', c.tick + seconds_ticks(s.search_seconds))
                local to = spot(c)
                if to == nil then return false end
                c.memory:set('huddle_spot', to)
                return true
            end,
            can_continue = function(c)
                local was = c.memory:get('huddle_spot')
                if was == nil or not c.pet.settled or not cold(c) then return false end
                if c.tick < (c.memory:get('huddle_next_check') or 0) then return true end
                -- Every 2 seconds: is its spot still its own, and are enough of them still there?
                c.memory:set('huddle_next_check', c.tick + 40)
                local to = spot(c)
                if to == nil then return false end
                -- A spot that moved (the huddle closed up, or made room for a wider body) is walked to afresh.
                if across(was, to) > MOVED then
                    c.memory:set('huddle_spot', to)
                    set_off(c)
                end
                return true
            end,
            start = function(c)
                c.memory:set('huddle_next_check', c.tick + 40)
                set_off(c)
            end,
            tick = function(c)
                local to = c.memory:get('huddle_spot')
                if to == nil then return end
                local here = c.pet.position
                local place = c.memory:get('huddle_place')
                if place ~= nil then
                    if across(here, place) <= WAKE then return end
                    set_off(c)
                end
                local away = across(here, to)
                if away <= ARRIVED then return settle(c) end
                local nearest = c.memory:get('huddle_nearest')
                if nearest == nil or away <= nearest - GAIN then
                    c.memory:set('huddle_nearest', away)
                    c.memory:set('huddle_patience', c.tick + PATIENCE)
                elseif c.tick >= (c.memory:get('huddle_patience') or 0) then
                    return settle(c)
                end
                c.pet:steer_onto(to, c.settings.speed * c.pet.species.speed)
            end,
            stop = function(c)
                c.memory:forget('huddle_spot')
                c.memory:forget('huddle_place')
                c.pet:stop()
            end
        }
    }
}
