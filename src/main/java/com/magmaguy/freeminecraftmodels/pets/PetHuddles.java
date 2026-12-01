package com.magmaguy.freeminecraftmodels.pets;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The huddles under way, and c.pet:huddle_spot. A huddle is the pets of one species, wild ones together or one
 * owner's together, that asked for a spot near one another: the first to ask forms it where the group stands, with a
 * spot kept for each of its kin that could come, nearest the middle first, and those that ask later join the huddle
 * whose middle is within their radius. See {@link Huddle} for the spots.
 * <p>
 * The members of a huddle do not push one another (LivingEntity's collidable exemptions). Two bodies whose boxes meet
 * are shoved apart by Minecraft a twentieth of a block a tick each, which on ice carries one most of a block: a pet
 * walking to a spot past another that already stood on its own bounced off it, and knocked it off its spot. They
 * still give way to players and to every other mob. The exemptions end when the pet leaves the huddle; Minecraft
 * does not save them. Server thread only.
 */
final class PetHuddles {
    /** The huddles are looked over for members that left this often, in ticks. */
    private static final long SWEEP_TICKS = 100L;

    private static final class Group {
        final Huddle huddle;
        final World world;
        final String species;
        final boolean wild;
        final UUID owner;
        // Its members' bodies by id: the ones exempt from one another's pushes.
        final Map<UUID, LivingEntity> bodies = new HashMap<>();

        Group(Huddle huddle, World world, PetControl first) {
            this.huddle = huddle;
            this.world = world;
            this.species = first.species().id();
            this.wild = first.isWild();
            this.owner = first.ownerId();
        }
    }

    // Each member's huddle, by its body's id.
    private static final Map<UUID, Group> byBody = new HashMap<>();
    private static final List<Group> groups = new ArrayList<>();

    private PetHuddles() {
    }

    /**
     * This pet's spot in its huddle: the one it is in while that is still its kind's, in its world and within twice
     * {@code radius}; else the nearest huddle of its kind whose middle is within {@code radius}; else a new one formed
     * with {@code kin}, its kin within radius, {@code ring} blocks between its spots. Null when the huddle has no
     * spot it could stand on, or there is no ground to form one on.
     */
    static Location spot(PetControl pet, LivingEntity body, List<LivingEntity> kin, double radius, double ring,
                         long now) {
        World world = body.getWorld();
        UUID id = body.getUniqueId();
        Location here = body.getLocation();
        Group group = byBody.get(id);
        if (group != null && !(group.world == world && group.huddle.includes(id) && belongs(group, pet)
                && within(group, here, 2D * radius))) {
            leave(group, id);
            group = null;
        }
        if (group == null) group = nearest(pet, world, here, radius);
        MarchRoute.Ground ground = PetMarches.ground(world);
        if (group == null) group = form(pet, body, kin, ring, now, ground);
        if (group == null) return null;
        Vector spot = group.huddle.spot(id, here.toVector(), width(body), now, ground);
        if (spot == null) {
            leave(group, id);
            return null;
        }
        join(group, id, body);
        return spot.toLocation(world);
    }

    /** Once a pet tick: every {@link #SWEEP_TICKS}, the members that left and the huddles nobody is in. */
    static void tick(long now) {
        if (groups.isEmpty() || now % SWEEP_TICKS != 0L) return;
        for (int next = groups.size() - 1; next >= 0; next--) {
            Group group = groups.get(next);
            group.huddle.sweep(now);
            for (UUID id : new ArrayList<>(group.bodies.keySet())) if (!group.huddle.includes(id)) leave(group, id);
            if (group.bodies.isEmpty()) groups.remove(next);
        }
    }

    /** Forgets every huddle, and lets its members push one another again. */
    static void clear() {
        for (Group group : groups) for (UUID id : new ArrayList<>(group.bodies.keySet())) leave(group, id);
        byBody.clear();
        groups.clear();
    }

    /**
     * A new huddle where this pet and its kin stand. A spot is kept for each of its kin that could come, taken
     * nearest the middle first: those nearest get the innermost spots and reach them first, so nobody has to get past
     * a ring that already stands. Kin in another huddle, told to stay or out of their owner's range are left out.
     * Null when none of them stands on ground.
     */
    private static Group form(PetControl pet, LivingEntity body, List<LivingEntity> kin, double ring, long now,
                              MarchRoute.Ground ground) {
        PetManager manager = PetManager.get();
        List<LivingEntity> bodies = new ArrayList<>(kin.size() + 1);
        bodies.add(body);
        for (LivingEntity other : kin) {
            PetControl control = manager == null ? null : manager.pet(other);
            if (control == null || byBody.containsKey(other.getUniqueId()) || !PetMotion.settled(control, other))
                continue;
            bodies.add(other);
        }
        Vector middle = new Vector();
        for (LivingEntity each : bodies) middle.add(each.getLocation().toVector());
        middle.multiply(1D / bodies.size());
        Vector mean = middle.clone();
        bodies.sort(Comparator.comparingDouble(each -> each.getLocation().toVector().distanceSquared(mean)));
        int feet = ground.standing(middle.getBlockX(), (int) Math.round(middle.getY()), middle.getBlockZ());
        // Their middle is over water, a hole or a wall: the huddle forms round the one of them nearest it that
        // stands on ground instead.
        for (int next = 0; feet == MarchRoute.Ground.NO_FOOTING && next < bodies.size(); next++) {
            Location at = bodies.get(next).getLocation();
            feet = ground.standing(at.getBlockX(), at.getBlockY(), at.getBlockZ());
            if (feet != MarchRoute.Ground.NO_FOOTING) middle = at.toVector();
        }
        if (feet == MarchRoute.Ground.NO_FOOTING) return null;
        middle.setY(feet);
        Huddle huddle = new Huddle(middle, feet, ring);
        // Every body's width first, so the spots are as far apart as they will be before any is taken.
        for (LivingEntity each : bodies) huddle.fit(width(each));
        Group group = new Group(huddle, body.getWorld(), pet);
        for (LivingEntity each : bodies)
            if (huddle.spot(each.getUniqueId(), each.getLocation().toVector(), width(each), now, ground) != null)
                join(group, each.getUniqueId(), each);
        if (group.bodies.isEmpty()) return null;
        groups.add(group);
        return group;
    }

    /** The huddle of this pet's kind whose middle is nearest it, within radius; null when there is none. */
    private static Group nearest(PetControl pet, World world, Location here, double radius) {
        Group nearest = null;
        double least = radius * radius;
        for (Group group : groups) {
            if (group.world != world || !belongs(group, pet)) continue;
            double distance = group.huddle.middle().distanceSquared(here.toVector());
            if (distance > least) continue;
            least = distance;
            nearest = group;
        }
        return nearest;
    }

    /** Makes this body a member: it and the huddle's other members no longer push each other. */
    private static void join(Group group, UUID id, LivingEntity body) {
        byBody.put(id, group);
        if (group.bodies.put(id, body) == body) return;
        for (Map.Entry<UUID, LivingEntity> other : group.bodies.entrySet()) {
            if (other.getKey().equals(id)) continue;
            body.getCollidableExemptions().add(other.getKey());
            other.getValue().getCollidableExemptions().add(id);
        }
    }

    /** Takes this body out of the huddle: its spot is free, and it and the members push each other again. */
    private static void leave(Group group, UUID id) {
        group.huddle.leave(id);
        byBody.remove(id, group);
        LivingEntity body = group.bodies.remove(id);
        for (Map.Entry<UUID, LivingEntity> other : group.bodies.entrySet()) {
            other.getValue().getCollidableExemptions().remove(id);
            if (body != null) body.getCollidableExemptions().remove(other.getKey());
        }
    }

    private static boolean belongs(Group group, PetControl pet) {
        if (!pet.species().id().equals(group.species) || pet.isWild() != group.wild) return false;
        return group.wild || group.owner.equals(pet.ownerId());
    }

    private static boolean within(Group group, Location here, double reach) {
        return group.huddle.middle().distanceSquared(here.toVector()) <= reach * reach;
    }

    private static double width(LivingEntity body) {
        return body.getBoundingBox().getWidthX();
    }
}
