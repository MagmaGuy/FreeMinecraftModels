package com.magmaguy.freeminecraftmodels.customentity.core;

import org.bukkit.Location;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ray hits on model boxes: entering from outside against starting inside, and which of two boxes a click means. */
class OrientedBoundingBoxRayHitTest {

    /** A 3 x 5.56 x 3 box standing on y 0, centred on x, z: the size of an EternalTD tower's box. */
    private static OrientedBoundingBox tower(double x, double z) {
        return new OrientedBoundingBox(new Vector3d(x, 2.78D, z), 3D, 5.56D, 3D);
    }

    /** An eye at x, y, z looking along +Z (yaw 0 faces south, +Z). */
    private static Location eyeFacingSouth(double x, double y, double z) {
        return new Location(null, x, y, z, 0F, 0F);
    }

    @Test
    void aRayFromOutsideReportsWhereItEntersTheBox() {
        OrientedBoundingBox.RayHit hit = tower(0D, 3D).rayHitIfWithinReach(eyeFacingSouth(0D, 2D, 0D), 6D);
        assertNotNull(hit);
        assertFalse(hit.eyeInside());
        assertEquals(1.5D, hit.distance(), 1e-9);
    }

    @Test
    void aRayFromInsideReportsWhereItLeavesTheBox() {
        OrientedBoundingBox.RayHit hit = tower(0D, 0D).rayHitIfWithinReach(eyeFacingSouth(0D, 2D, 0.6D), 6D);
        assertNotNull(hit);
        assertTrue(hit.eyeInside());
        assertEquals(0.9D, hit.distance(), 1e-9);
    }

    @Test
    void aBoxOutOfReachIsNoHit() {
        assertNull(tower(0D, 10D).rayHitIfWithinReach(eyeFacingSouth(0D, 2D, 0D), 3D));
    }

    @Test
    void standingOverANeighbouringSquareTheTowerInFrontWins() {
        // Squares 3 blocks apart along Z; the eye stands 2.4 blocks short of the front tower's centre, so it is
        // inside the neighbour's box (z -4.5..-1.5) and 0.9 blocks from the front tower's face.
        Location eye = eyeFacingSouth(0D, 2.1D, -2.4D);
        OrientedBoundingBox.RayHit neighbour = tower(0D, -3D).rayHitIfWithinReach(eye, 6D);
        OrientedBoundingBox.RayHit front = tower(0D, 0D).rayHitIfWithinReach(eye, 6D);
        assertNotNull(neighbour);
        assertNotNull(front);
        assertTrue(neighbour.eyeInside());
        assertFalse(front.eyeInside());
        // Both meet the ray 0.9 blocks out (the neighbour where the ray leaves it), so distance cannot decide.
        assertTrue(front.beats(neighbour));
        assertFalse(neighbour.beats(front));
    }

    @Test
    void anEnteredBoxBeatsAHeldOneEvenWhenTheHeldOneEndsNearer() {
        OrientedBoundingBox.RayHit held = new OrientedBoundingBox.RayHit(0.2D, true);
        OrientedBoundingBox.RayHit entered = new OrientedBoundingBox.RayHit(2.5D, false);
        assertTrue(entered.beats(held));
        assertFalse(held.beats(entered));
    }

    @Test
    void betweenTwoEnteredBoxesOrBetweenTwoHeldBoxesTheNearerWins() {
        assertTrue(new OrientedBoundingBox.RayHit(1D, false).beats(new OrientedBoundingBox.RayHit(2D, false)));
        assertFalse(new OrientedBoundingBox.RayHit(2D, false).beats(new OrientedBoundingBox.RayHit(1D, false)));
        assertTrue(new OrientedBoundingBox.RayHit(1D, true).beats(new OrientedBoundingBox.RayHit(2D, true)));
    }

    @Test
    void containmentFollowsTheBoxRotation() {
        OrientedBoundingBox box = new OrientedBoundingBox(new Location(null, 0D, 0D, 0D), 4D, 2D, 1D);
        // A box turns by -yaw - 90 degrees, so yaw -90 leaves it 4 wide along X and 1 deep along Z.
        box.update(new Location(null, 0D, 0D, 0D, -90F, 0F));
        assertTrue(box.containsPoint(1.8D, 0.5D, 0D));
        assertFalse(box.containsPoint(0D, 0.5D, 1.8D));
        box.update(new Location(null, 0D, 0D, 0D, 0F, 0F));
        // A quarter turn swaps the long side onto Z.
        assertFalse(box.containsPoint(1.8D, 0.5D, 0D));
        assertTrue(box.containsPoint(0D, 0.5D, 1.8D));
    }

    @Test
    void reachIsTheConfiguredDistanceRaisedToThePlayersOwnRange() {
        assertEquals(3D, OrientedBoundingBox.reach(3D, 3D));   // survival, default config
        assertEquals(5D, OrientedBoundingBox.reach(3D, 5D));   // creative reaches as far as the client does
        assertEquals(6D, OrientedBoundingBox.reach(6D, 5D));   // props' longer default stays
        assertEquals(10D, OrientedBoundingBox.reach(10D, 3D)); // an admin's raised value stays
    }
}
