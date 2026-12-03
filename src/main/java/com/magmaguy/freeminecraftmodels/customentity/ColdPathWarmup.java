package com.magmaguy.freeminecraftmodels.customentity;

import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.freeminecraftmodels.mobbehaviors.MobBehaviors;
import com.magmaguy.magmacore.scripting.tables.LuaLivingEntityTable;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;

import java.util.Map;
import java.util.TreeMap;

/**
 * Takes the cold cost out of the first model a script puts on a mob, and of the first mob behaviors it lays over one.
 * <p>
 * The first {@code apply_model} after a boot took 66-76 ms and the first {@code override_ai} 35 ms, against 5-9 ms
 * and 3-5 ms once warm: the JVM loading, linking and first running FreeMinecraftModels' spawn path, the NMS packet
 * entities under it and MagmaCore's Mind program builder. A Lua callback has a 50 ms CPU budget that counts that work,
 * so the first Nutcracker march after a boot failed. This pays the cost once per class load (a reload keeps the
 * classes linked; a new jar starts cold), on the server thread, outside any Lua limit, as
 * {@code PetManager.warmEntityTables} does for the Lua entity tables.
 * <p>
 * It leaves nothing behind. The body is an armor stand made with {@code World.createEntity} and never added to a
 * world: no spawn event, no tracker, no save, no randomised spawn data. Its model runs the real spawn path: display
 * and interaction packet entities, and on a server with Geyser or Floodgate the Bedrock carrier, a packet entity whose
 * definition the Bedrock bridge only encodes and keeps until a Bedrock player is shown such a model (nothing goes to
 * Geyser or to a client). As a {@link ModeledEntity#warmUpProbe} it is never published to the model clock, so it has
 * no viewers and no packet reaches a player; the Bedrock binding to the body is skipped too, since the body is not in
 * a world. It skips {@link DynamicEntity#create}'s per-player hiding, which would send each online player a removal
 * packet. It is then removed keeping its body, which drops every registration the spawn made; the body is left to the
 * garbage collector. The mob behaviors are asked for that same body, which they refuse at the
 * borrow check because it is not in a world, after building the program for them, so no mob's AI changes.
 */
public final class ColdPathWarmup {
    private static boolean modelPathWarm;
    private static boolean behaviorPathWarm;

    private ColdPathWarmup() {
    }

    /**
     * Runs whatever is still cold. Server thread, once the models and mob behaviors have loaded. Parts with nothing
     * to warm yet, such as a server with no models, wait for the next initialization.
     */
    public static void run() {
        if (modelPathWarm && behaviorPathWarm) return;
        if (Bukkit.getWorlds().isEmpty()) return;
        World world = Bukkit.getWorlds().get(0);
        Location location = world.getSpawnLocation();
        ArmorStand body;
        try {
            body = world.createEntity(location, ArmorStand.class);
        } catch (RuntimeException | LinkageError failure) {
            Logger.warn("Could not prepare FreeMinecraftModels' first model spawn ahead of time: " + failure);
            modelPathWarm = behaviorPathWarm = true;
            return;
        }
        if (!modelPathWarm) warmModelPath(body, location);
        if (!behaviorPathWarm) warmBehaviorPath(body);
    }

    private static void warmModelPath(ArmorStand body, Location location) {
        String model = anyModel();
        if (model == null) return;
        modelPathWarm = true;
        DynamicEntity probe = null;
        try {
            probe = new DynamicEntity(model, location);
            probe.warmUpProbe = true;
            probe.spawn(body);
            // What apply_model hands back to Lua.
            LuaLivingEntityTable.build(body);
        } catch (RuntimeException | LinkageError failure) {
            Logger.warn("Could not prepare FreeMinecraftModels' first model spawn ahead of time: " + failure);
        } finally {
            if (probe != null) {
                try {
                    probe.removeKeepingBody();
                } catch (RuntimeException | LinkageError ignored) {
                    // A failed spawn already rolled itself back.
                }
            }
        }
    }

    private static void warmBehaviorPath(ArmorStand body) {
        var overlays = MobBehaviors.get();
        if (overlays == null || overlays.behaviors().isEmpty()) return;
        behaviorPathWarm = true;
        try {
            overlays.apply(body, com.magmaguy.magmacore.ai.overlay.MindOverlayRequest.of(overlays.behaviors()));
        } catch (RuntimeException | LinkageError failure) {
            Logger.warn("Could not prepare FreeMinecraftModels' first mob behaviors ahead of time: " + failure);
        }
    }

    /** The first loaded model by name, so every boot warms the same one; null when none loaded. */
    private static String anyModel() {
        Map<String, FileModelConverter> models = new TreeMap<>(FileModelConverter.getConvertedFileModels());
        for (Map.Entry<String, FileModelConverter> entry : models.entrySet())
            if (entry.getValue().getSkeletonBlueprint() != null) return entry.getKey();
        return null;
    }
}
