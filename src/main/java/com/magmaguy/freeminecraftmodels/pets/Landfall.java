package com.magmaguy.freeminecraftmodels.pets;

import org.bukkit.util.Vector;

/**
 * How a swimmer bound for a point on land gets out from under ice. The body's path search gives up after a few
 * hundred blocks and then leads to the block it got nearest its point with (see MagmaCore's
 * NativeMindEvenAmphibiousNavigation). Under an ice sheet that is the water right under the point: the hole it came in
 * by lies the other way, and a search that starts by heading for the point runs out before it has spread back that
 * far. The body swam up against the ice under its point and stayed there. So a swimmer that cannot come up where it
 * is, or whose point stands on ice over water, is sent to the nearest landing first (see {@link ShoreSearch#landing}):
 * a walk from there is one its search finds. Pure, over {@link Blocks}, so it needs no world. Server thread only.
 */
final class Landfall {
    /** How far a landing is looked for from the swimmer, in blocks across. */
    static final double REACH = 24D;
    /** How far up its own column a swimmer's water is followed to find its top. */
    static final int MAX_RISE = 16;

    private Landfall() {
    }

    /** The world's blocks as a swimmer meets them. */
    interface Blocks {
        /** Whether this block is water; false in a column that is not loaded. */
        boolean water(int x, int y, int z);

        /** Whether this block stops a body rising through it, as ice does; false in a column that is not loaded. */
        boolean roof(int x, int y, int z);
    }

    /**
     * Whether a swimmer at {@code from} has to land before it heads for {@code to}: it is in water, its point is not,
     * and it cannot come up where it is or its point stands on a roof over water. Costs a few blocks to tell.
     */
    static boolean needed(Blocks blocks, Vector from, Vector to) {
        int x = (int) Math.floor(from.getX()), y = (int) Math.floor(from.getY()), z = (int) Math.floor(from.getZ());
        if (!blocks.water(x, y, z)) return false;
        int toX = (int) Math.floor(to.getX()), toY = (int) Math.floor(to.getY()), toZ = (int) Math.floor(to.getZ());
        if (blocks.water(toX, toY, toZ)) return false;
        return blocks.roof(x, surface(blocks, x, y, z) + 1, z) || overWater(blocks, toX, toY, toZ);
    }

    /**
     * Where a swimmer at {@code from} that has to land (see {@link #needed}) makes for first on its way to
     * {@code to}: the standing spot of its landing. Null when there is no landing within {@link #REACH}: a look at
     * every column that far round it, so whoever asks should not ask again at once.
     */
    static Vector landing(Blocks blocks, ShoreSearch.Terrain terrain, Vector from, Vector to) {
        int x = (int) Math.floor(from.getX()), y = (int) Math.floor(from.getY()), z = (int) Math.floor(from.getZ());
        ShoreSearch.Shore landing = ShoreSearch.landing(terrain, from, surface(blocks, x, y, z), to, REACH);
        return landing == null ? null : landing.stand();
    }

    /** {@link #landing} for a swimmer that {@link #needed} it; null for one that goes straight to its point. */
    static Vector via(Blocks blocks, ShoreSearch.Terrain terrain, Vector from, Vector to) {
        return needed(blocks, from, to) ? landing(blocks, terrain, from, to) : null;
    }

    /** The height of the top water block over the water block at x, y, z, followed at most {@link #MAX_RISE} up. */
    static int surface(Blocks blocks, int x, int y, int z) {
        int top = y;
        while (top - y < MAX_RISE && blocks.water(x, top + 1, z)) top++;
        return top;
    }

    /**
     * Whether a body with its feet in this block stands on a roof over water: on ice one or two blocks thick with
     * water under it. A swimmer heading for such a point is led under the roof even from open water.
     */
    static boolean overWater(Blocks blocks, int x, int feet, int z) {
        if (!blocks.roof(x, feet - 1, z)) return false;
        return blocks.water(x, feet - 2, z) || blocks.roof(x, feet - 2, z) && blocks.water(x, feet - 3, z);
    }
}
