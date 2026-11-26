package com.magmaguy.freeminecraftmodels.config.props.premade;

import com.magmaguy.freeminecraftmodels.config.props.PropScriptLuaConfigFields;

import java.util.List;

public class PickupablePropConfig extends PropScriptLuaConfigFields {
    public PickupablePropConfig() {
        super("pickupable");
    }

    @Override
    public String getSource() {
        return """
                local function can_bypass_region_protection(context)
                    local player = context.event and context.event.player
                    if not player then return false end
                    if player.has_permission and player:has_permission("freeminecraftmodels.bypassregionprotection") then
                        return true
                    end
                    return player.is_op == true
                end

                -- Inside a claim or region, only players who may build there (its owner,
                -- trusted players, region members) can pick the prop up or use it.
                local function may_build_here(context, loc)
                    local player = context.event and context.event.player
                    if player then return em.location.can_build(player, loc) end
                    return not em.location.is_protected(loc)
                end

                local function is_blocked(context)
                    local loc = context.prop.current_location
                    if loc and not can_bypass_region_protection(context)
                            and (em.location.is_in_dungeon(loc) or not may_build_here(context, loc)) then
                        if context.event then context.event:cancel() end
                        return true
                    end
                    return false
                end

                return {
                    api_version = 1,
                    on_spawn = function(context)
                        context.state.hits = 0
                        context.state.reset_task = nil
                    end,
                    on_left_click = function(context)
                        if context.event then
                            context.event:cancel()
                        end
                        if is_blocked(context) then return end
                        context.prop:hurt_visual()
                        local state = context.state
                        state.hits = (state.hits or 0) + 1
                        if state.hits >= 3 then
                            state.hits = 0
                            context.prop:pickup()
                            return
                        end
                        -- reset hit counter after 100 ticks (5 seconds)
                        if state.reset_task then
                            context.scheduler:cancel(state.reset_task)
                        end
                        state.reset_task = context.scheduler:run_later(100, function()
                            state.hits = 0
                            state.reset_task = nil
                        end)
                    end,
                    on_right_click = function(context)
                        -- Block mount fallback in protected zones / dungeons
                        is_blocked(context)
                    end
                }
                """;
    }

    @Override
    public List<String> getLegacySources() {
        // Unedited copies of these older defaults are replaced with getSource() on startup. The first
        // (2.x to 2.17.0) refused everyone but ops and bypass holders inside any claim or region, owners too.
        return List.of("""
                local function can_bypass_region_protection(context)
                    local player = context.event and context.event.player
                    if not player then return false end
                    if player.has_permission and player:has_permission("freeminecraftmodels.bypassregionprotection") then
                        return true
                    end
                    return player.is_op == true
                end

                local function is_blocked(context)
                    local loc = context.prop.current_location
                    if loc and not can_bypass_region_protection(context)
                            and (em.location.is_protected(loc) or em.location.is_in_dungeon(loc)) then
                        if context.event then context.event:cancel() end
                        return true
                    end
                    return false
                end

                return {
                    api_version = 1,
                    on_spawn = function(context)
                        context.state.hits = 0
                        context.state.reset_task = nil
                    end,
                    on_left_click = function(context)
                        if context.event then
                            context.event:cancel()
                        end
                        if is_blocked(context) then return end
                        context.prop:hurt_visual()
                        local state = context.state
                        state.hits = (state.hits or 0) + 1
                        if state.hits >= 3 then
                            state.hits = 0
                            context.prop:pickup()
                            return
                        end
                        -- reset hit counter after 100 ticks (5 seconds)
                        if state.reset_task then
                            context.scheduler:cancel(state.reset_task)
                        end
                        state.reset_task = context.scheduler:run_later(100, function()
                            state.hits = 0
                            state.reset_task = nil
                        end)
                    end,
                    on_right_click = function(context)
                        -- Block mount fallback in protected zones / dungeons
                        is_blocked(context)
                    end
                }
                """, """
                local function is_blocked(context)
                    local loc = context.prop.current_location
                    if loc and (em.location.is_protected(loc) or em.location.is_in_dungeon(loc)) then
                        if context.event then context.event:cancel() end
                        return true
                    end
                    return false
                end

                return {
                    api_version = 1,
                    on_spawn = function(context)
                        context.state.hits = 0
                        context.state.reset_task = nil
                    end,
                    on_left_click = function(context)
                        if context.event then
                            context.event:cancel()
                        end
                        if is_blocked(context) then return end
                        context.prop:hurt_visual()
                        local state = context.state
                        state.hits = (state.hits or 0) + 1
                        if state.hits >= 3 then
                            state.hits = 0
                            context.prop:pickup()
                            return
                        end
                        -- reset hit counter after 100 ticks (5 seconds)
                        if state.reset_task then
                            context.scheduler:cancel(state.reset_task)
                        end
                        state.reset_task = context.scheduler:run_later(100, function()
                            state.hits = 0
                            state.reset_task = nil
                        end)
                    end,
                    on_right_click = function(context)
                        -- Block mount fallback in protected zones / dungeons
                        is_blocked(context)
                    end
                }
                """);
    }
}
