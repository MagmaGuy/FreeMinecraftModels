package com.magmaguy.freeminecraftmodels.pets;

import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * One huddle: a middle that stays where it was put, spots round it, and which pet has which. The spots are a
 * honeycomb: one on the middle, then {@link #RINGS} rings round it, each ring a spacing further out and the spots of
 * a ring a spacing apart. Each spot is one pet's, so a pet that reaches its spot has a place nobody else is walking
 * to, and stands still on it.
 * <p>
 * The huddle used to have no shape of its own. Every pet picked an angle at random on one ring a block or less from
 * the middle of the group, which it worked out again every two seconds from where the others stood. A ring that size
 * holds three or four bodies, so a colony's spots lay on top of one another: Minecraft pushed the bodies apart, each
 * walked back onto its spot, and the middle they all measured from moved with every push.
 * <p>
 * A pet joins at the nearest free spot of the innermost ring that still has one it can stand on, and one that has a
 * spot moves in when a spot of a ring nearer the middle comes free, so the huddle closes up. A spot is stood on where
 * the ground there is within a step of the middle's (see {@link MarchRoute.Ground#standing}): not in water, not over
 * a drop. A member that has not asked for its spot for {@link #AWAY_TICKS} has left. Pure, so it needs no world.
 * Server thread only.
 */
final class Huddle {
    /** The rings of spots round the middle one: with it, 91 spots. */
    static final int RINGS = 5;
    /** A member that has not asked for its spot for this many ticks has left, and its spot is free. */
    static final long AWAY_TICKS = 200L;
    /**
     * The least the spots are apart, in widths of the widest body. Minecraft's boxes are squares that do not turn, and
     * a honeycomb's neighbour stands half a spacing across and 0.87 of one along, so two boxes a width wide clear
     * each other from 1.155 widths apart. The rest is room for a body that stops a little short of its spot.
     */
    static final double ROOM = 1.2D;
    private static final int NO_FOOTING = MarchRoute.Ground.NO_FOOTING;
    /** Each spot's place in spacings from the middle, the middle first and then ring by ring. */
    private static final double[][] LATTICE = lattice();
    static final int SPOTS = LATTICE.length;

    private static final class Member {
        int spot;
        long seen;
    }

    private final Vector middle;
    private final int feet;
    private double spacing;
    private final Map<UUID, Member> members = new HashMap<>();
    private final UUID[] holders = new UUID[SPOTS];

    /** A huddle round this middle, standing at feet, its spots spacing blocks apart until a body needs more room. */
    Huddle(Vector middle, int feet, double spacing) {
        this.middle = middle.clone();
        this.feet = feet;
        this.spacing = Math.max(0D, spacing);
    }

    Vector middle() {
        return middle.clone();
    }

    double spacing() {
        return spacing;
    }

    int size() {
        return members.size();
    }

    boolean includes(UUID id) {
        return members.containsKey(id);
    }

    /** Makes room for a body this wide: the spots move apart to {@link #ROOM} widths, and never back. */
    void fit(double width) {
        if (Double.isFinite(width)) spacing = Math.max(spacing, width * ROOM);
    }

    /**
     * This pet's spot, for a body this wide standing at {@code at}; asking keeps it for {@link #AWAY_TICKS} more. A
     * pet without one joins at the nearest free spot of the innermost ring that has one it can stand on. A member
     * moves to such a spot of a ring inside its own when there is one, and to any when its own can no longer be
     * stood on. Null when no spot is left for it, and it is then no member.
     */
    Vector spot(UUID id, Vector at, double width, long now, MarchRoute.Ground ground) {
        sweep(now);
        fit(width);
        Member member = members.get(id);
        int mine = member == null ? -1 : member.spot;
        boolean stands = mine >= 0 && standing(mine, ground) != NO_FOOTING;
        int next = free(at, ground, stands ? ring(mine) : RINGS + 1);
        if (next < 0) {
            if (!stands) {
                leave(id);
                return null;
            }
            next = mine;
        }
        if (member == null) members.put(id, member = new Member());
        else holders[mine] = null;
        member.spot = next;
        member.seen = now;
        holders[next] = id;
        return new Vector(x(next), standing(next, ground), z(next));
    }

    /** Gives up this pet's spot. */
    void leave(UUID id) {
        Member member = members.remove(id);
        if (member != null) holders[member.spot] = null;
    }

    /** Drops the members that have not asked for their spot for {@link #AWAY_TICKS}. */
    void sweep(long now) {
        for (Iterator<Member> each = members.values().iterator(); each.hasNext(); ) {
            Member member = each.next();
            if (now - member.seen <= AWAY_TICKS) continue;
            holders[member.spot] = null;
            each.remove();
        }
    }

    /**
     * The free spot nearest {@code at} in the innermost of the first {@code rings} rings (the middle counts as one)
     * that has a free spot a body can stand on; -1 when none has.
     */
    private int free(Vector at, MarchRoute.Ground ground, int rings) {
        for (int ring = 0; ring < rings; ring++) {
            int best = -1;
            double nearest = Double.MAX_VALUE;
            for (int spot = first(ring); spot < first(ring + 1); spot++) {
                if (holders[spot] != null) continue;
                double dx = x(spot) - at.getX(), dz = z(spot) - at.getZ();
                double distance = dx * dx + dz * dz;
                if (distance >= nearest || standing(spot, ground) == NO_FOOTING) continue;
                nearest = distance;
                best = spot;
            }
            if (best >= 0) return best;
        }
        return -1;
    }

    /** Where a body stands on this spot, within a step of the middle's height, or NO_FOOTING. */
    private int standing(int spot, MarchRoute.Ground ground) {
        return ground.standing((int) Math.floor(x(spot)), feet, (int) Math.floor(z(spot)));
    }

    private double x(int spot) {
        return middle.getX() + LATTICE[spot][0] * spacing;
    }

    private double z(int spot) {
        return middle.getZ() + LATTICE[spot][1] * spacing;
    }

    /** The first spot of a ring: 0 for the middle, and ring k holds 6k spots. */
    private static int first(int ring) {
        return ring == 0 ? 0 : 1 + 3 * ring * (ring - 1);
    }

    private static int ring(int spot) {
        int ring = 0;
        while (spot >= first(ring + 1)) ring++;
        return ring;
    }

    private static double[][] lattice() {
        double[][] spots = new double[first(RINGS + 1)][];
        spots[0] = new double[]{0D, 0D};
        // A ring's six sides in a honeycomb's own two directions, each step one spacing long.
        int[][] sides = {{-1, 1}, {-1, 0}, {0, -1}, {1, -1}, {1, 0}, {0, 1}};
        int index = 1;
        for (int ring = 1; ring <= RINGS; ring++) {
            int across = ring, along = 0;
            for (int[] side : sides)
                for (int step = 0; step < ring; step++) {
                    spots[index++] = new double[]{across + along / 2D, along * Math.sqrt(3D) / 2D};
                    across += side[0];
                    along += side[1];
                }
        }
        return spots;
    }
}
