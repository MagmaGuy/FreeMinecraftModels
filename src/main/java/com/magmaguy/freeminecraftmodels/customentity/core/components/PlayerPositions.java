package com.magmaguy.freeminecraftmodels.customentity.core.components;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The players of each world and where they stood, read once per hitbox or viewer pass instead of once per model. A
 * pass checks every model against the players of its world; reading the world's players and each one's location for
 * every model made a list and a location per model and player. A world is read the first time a model in it asks,
 * so a world without such models costs nothing, and a world without players gives none to check. Primary thread, for
 * one pass only.
 */
public final class PlayerPositions {
    private final Map<World, InWorld> byWorld = new HashMap<>();

    /** The players of this world, and where each stood, as the pass first saw them. */
    public InWorld of(World world) {
        return byWorld.computeIfAbsent(world, InWorld::read);
    }

    /** One world's players and their positions, by index. */
    public static final class InWorld {
        private final Player[] players;
        private final double[] x, y, z;
        // Below this many players a look at each is cheaper than any index.
        private static final int INDEXED_PLAYERS = 24;
        // Sorting the players costs about as much as this many looks at each, so a pass over a few models never sorts.
        private static final int INDEXED_SEARCHES = 32;
        private static final int INDEX_BITS = 16;
        private int searches;
        // The players from west to east, once enough models have asked.
        private int[] eastward;
        // What the last search found; one buffer for the whole pass.
        private int[] found;

        private InWorld(Player[] players, double[] x, double[] y, double[] z) {
            this.players = players;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        private static InWorld read(World world) {
            List<Player> list = world.getPlayers();
            int size = list.size();
            Player[] players = new Player[size];
            double[] x = new double[size], y = new double[size], z = new double[size];
            for (int i = 0; i < size; i++) {
                Player player = list.get(i);
                Location at = player.getLocation();
                players[i] = player;
                x[i] = at.getX();
                y[i] = at.getY();
                z[i] = at.getZ();
            }
            return new InWorld(players, x, y, z);
        }

        public int size() {
            return players.length;
        }

        public Player player(int index) {
            return players[index];
        }

        /**
         * Finds the players nearer to the point than {@code reachSquared}, measured as {@link #distanceSquared} does,
         * and returns how many there are. {@link #found} gives them, in the order of the world's player list, until
         * the next search.
         */
        public int search(double px, double py, double pz, double reachSquared) {
            int size = players.length;
            if (found == null) found = new int[size];
            if (eastward == null && size >= INDEXED_PLAYERS && size < 1 << INDEX_BITS && ++searches > INDEXED_SEARCHES)
                eastward = sortEastward();
            if (eastward != null) {
                // A block over on both sides, so no rounding leaves out a player the exact distance below lets in.
                double reach = Math.sqrt(reachSquared) + 1;
                int from = firstFrom(px - reach), to = firstFrom(px + reach);
                // In a crowd nearly everyone is in reach, and putting them back in order costs more than it saves.
                if (to - from < size / 4) {
                    int count = 0;
                    for (int place = from; place < to; place++) {
                        int index = eastward[place];
                        if (distanceSquared(index, px, py, pz) < reachSquared) found[count++] = index;
                    }
                    if (count > 1) Arrays.sort(found, 0, count);
                    return count;
                }
            }
            int count = 0;
            for (int index = 0; index < size; index++)
                if (distanceSquared(index, px, py, pz) < reachSquared) found[count++] = index;
            return count;
        }

        /** The index of a player the last {@link #search} found. */
        public int found(int place) {
            return found[place];
        }

        /** The first place in {@link #eastward} whose player is not west of {@code west}. */
        private int firstFrom(double west) {
            int low = 0, high = eastward.length;
            while (low < high) {
                int middle = (low + high) >>> 1;
                if (x[eastward[middle]] < west) low = middle + 1;
                else high = middle;
            }
            return low;
        }

        /**
         * Sorts by x with the player's index in the lowest bits. Players less than a thousandth of a block apart may
         * come out in index order instead, which the extra block in {@link #search} covers. A position that is not a
         * number sorts last; it is in nobody's reach.
         */
        private int[] sortEastward() {
            int indexMask = (1 << INDEX_BITS) - 1;
            long[] keys = new long[x.length];
            for (int index = 0; index < keys.length; index++) {
                long bits = Double.doubleToLongBits(x[index]);
                // Flipping a negative number's other bits makes the bit patterns sort as the numbers do.
                long ordered = bits ^ ((bits >> 63) & Long.MAX_VALUE);
                keys[index] = (ordered & ~(long) indexMask) | index;
            }
            Arrays.sort(keys);
            int[] order = new int[keys.length];
            for (int place = 0; place < order.length; place++) order[place] = (int) (keys[place] & indexMask);
            return order;
        }

        /** The squared distance from player {@code index} to the point, as {@link Location#distanceSquared} gives it. */
        public double distanceSquared(int index, double px, double py, double pz) {
            double dx = x[index] - px, dy = y[index] - py, dz = z[index] - pz;
            return dx * dx + dy * dy + dz * dz;
        }
    }
}
