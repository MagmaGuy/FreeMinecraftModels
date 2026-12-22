package com.magmaguy.freeminecraftmodels.customentity.core;

import org.bukkit.Location;
import org.bukkit.util.BoundingBox;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The projectile sweep skips a model whose circumscribed sphere is out of reach, so that sphere must hold the whole box. */
class OrientedBoundingBoxSweepReachTest {

    @Test
    void theRadiusReachesTheCorners() {
        OrientedBoundingBox box = new OrientedBoundingBox(new Vector3d(0D, 0D, 0D), 2D, 4D, 4D);
        assertEquals(3D, box.circumscribedRadius(), 1e-9);
    }

    @Test
    void nothingTheExactTestsAcceptIsOutOfReach() {
        Random random = new Random(7);
        int touching = 0;
        for (int i = 0; i < 20_000; i++) {
            double width = 0.2D + random.nextDouble() * 6D, height = 0.2D + random.nextDouble() * 6D, depth = 0.2D + random.nextDouble() * 6D;
            OrientedBoundingBox box = new OrientedBoundingBox(new Location(null, 0D, 0D, 0D), width, height, depth);
            box.update(new Location(null, random.nextDouble(), random.nextDouble(), random.nextDouble(), random.nextFloat() * 360F, 0F));
            double x = (random.nextDouble() - 0.5D) * 12D, y = (random.nextDouble() - 0.5D) * 12D, z = (random.nextDouble() - 0.5D) * 12D;
            BoundingBox arrow = new BoundingBox(x - 0.25D, y - 0.25D, z - 0.25D, x + 0.25D, y + 0.25D, z + 0.25D);
            if (!box.intersectsAABBCoherently(arrow)) continue;
            touching++;
            double reach = box.circumscribedRadius() + Math.sqrt(3D) * 0.25D + 1e-9;
            assertTrue(box.distanceFromCenter(x, y, z) <= reach);
        }
        assertTrue(touching > 500);
    }
}
