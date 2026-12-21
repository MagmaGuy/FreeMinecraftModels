package com.magmaguy.freeminecraftmodels.workbench;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.joml.Matrix3d;
import org.joml.Matrix4d;
import org.joml.Vector3d;

import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.awt.image.DataBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** One orthographic photo of a cuboid item model, taken during pack generation. */
final class FurnitureRenderer {
    static final int SIZE = 128;

    // Top-left, top-right and bottom-left corners in Minecraft face UV order.
    // The corner bits select high X, high Y and low Z respectively.
    private enum Side {
        south(2, 3, 0), north(7, 6, 5), west(6, 2, 4), east(3, 7, 1), up(6, 7, 2), down(0, 1, 4);

        final int origin, right, bottom;
        Side(int origin, int right, int bottom) {
            this.origin = origin;
            this.right = right;
            this.bottom = bottom;
        }
    }

    private record Face(Vector3d start, Vector3d u, Vector3d v, BufferedImage image,
                        double u0, double v0, double du, double dv, int turns, double light) {}

    private final List<Face> faces = new ArrayList<>();
    private final Vector3d min = new Vector3d(Double.POSITIVE_INFINITY);
    private final Vector3d max = new Vector3d(Double.NEGATIVE_INFINITY);

    static BufferedImage render(JsonObject model, Map<String, BufferedImage> textures, Double yaw, Double pitch) {
        var gui = model.has("display") ? model.getAsJsonObject("display").getAsJsonObject("gui") : null;
        Vector3d rotation = gui != null && gui.has("rotation") ? vector(gui.getAsJsonArray("rotation"))
                : new Vector3d(20.5, 138, 0);
        Matrix3d camera = new Matrix3d().rotateXYZ(Math.toRadians(pitch == null ? rotation.x : pitch),
                Math.toRadians(yaw == null ? rotation.y : yaw), Math.toRadians(rotation.z));
        var renderer = new FurnitureRenderer();
        for (var element : model.getAsJsonArray("elements"))
            renderer.cube(element.getAsJsonObject(), textures, camera, new Matrix4d());
        return renderer.paint();
    }

    private static Vector3d vector(JsonArray values) {
        return new Vector3d(values.get(0).getAsDouble(), values.get(1).getAsDouble(), values.get(2).getAsDouble());
    }

    void cube(JsonObject cube, Map<String, BufferedImage> textures, Matrix3d camera, Matrix4d pose) {
        var from = vector(cube.getAsJsonArray("from"));
        var to = vector(cube.getAsJsonArray("to"));
        var turn = new Matrix3d();
        var pivot = new Vector3d();
        if (cube.has("rotation")) {
            var r = cube.getAsJsonObject("rotation");
            pivot = vector(r.getAsJsonArray("origin"));
            if (r.has("axis")) {
                double angle = Math.toRadians(r.get("angle").getAsDouble());
                switch (r.get("axis").getAsString()) {
                    case "x" -> turn.rotateX(angle);
                    case "y" -> turn.rotateY(angle);
                    case "z" -> turn.rotateZ(angle);
                    default -> throw new IllegalArgumentException("Invalid rotation axis");
                }
            } else {
                turn.rotateXYZ(angle(r, "x"), angle(r, "y"), angle(r, "z"));
            }
        }
        var corners = new Vector3d[8];
        for (int i = 0; i < 8; i++) {
            var point = new Vector3d((i & 1) == 0 ? from.x : to.x, (i & 2) == 0 ? from.y : to.y,
                    (i & 4) == 0 ? to.z : from.z);
            corners[i] = camera.transform(pose.transformPosition(turn.transform(point.sub(pivot)).add(pivot)));
        }
        for (var entry : cube.getAsJsonObject("faces").entrySet()) {
            var side = Side.valueOf(entry.getKey());
            var start = corners[side.origin];
            var u = new Vector3d(corners[side.right]).sub(start);
            var v = new Vector3d(corners[side.bottom]).sub(start);
            var normal = v.cross(u, new Vector3d());
            if (normal.z < 1e-8) continue;
            var face = entry.getValue().getAsJsonObject();
            var image = textures.get(face.get("texture").getAsString());
            if (image == null) throw new IllegalArgumentException("Unresolved face texture");
            var uv = face.getAsJsonArray("uv");
            double x = uv.get(0).getAsDouble(), y = uv.get(1).getAsDouble();
            int turns = face.has("rotation") ? face.get("rotation").getAsInt() / 90 : 0;
            double light = .75 + .34 * Math.max(0, normal.normalize().dot(-.44, .8, .41));
            faces.add(new Face(start, u, v, image, x, y, uv.get(2).getAsDouble() - x,
                    uv.get(3).getAsDouble() - y, turns & 3, light));
            for (var p : List.of(start, corners[side.right], corners[side.bottom], new Vector3d(start).add(u).add(v))) {
                min.min(p);
                max.max(p);
            }
        }
    }

    private static double angle(JsonObject rotation, String axis) {
        return rotation.has(axis) ? Math.toRadians(rotation.get(axis).getAsDouble()) : 0;
    }

    BufferedImage paint() {
        double extent = Math.max(max.x - min.x, max.y - min.y);
        if (!Double.isFinite(extent) || extent <= 0) throw new IllegalArgumentException("No visible faces");
        double scale = SIZE * .89 / extent;
        var center = new Vector3d(min).add(max).mul(.5);
        var pixels = new int[SIZE * SIZE];
        var depth = new double[pixels.length];
        Arrays.fill(depth, Double.NEGATIVE_INFINITY);
        for (Face face : faces) {
            var a = new Vector3d(face.start).sub(center).mul(scale, -scale, 1).add(SIZE / 2., SIZE / 2., 0);
            var u = new Vector3d(face.u).mul(scale, -scale, 1);
            var v = new Vector3d(face.v).mul(scale, -scale, 1);
            double det = u.x * v.y - u.y * v.x;
            int x0 = Math.max(0, (int) (a.x + Math.min(u.x, 0) + Math.min(v.x, 0)));
            int y0 = Math.max(0, (int) (a.y + Math.min(u.y, 0) + Math.min(v.y, 0)));
            double x1 = Math.min(SIZE, a.x + Math.max(u.x, 0) + Math.max(v.x, 0));
            double y1 = Math.min(SIZE, a.y + Math.max(u.y, 0) + Math.max(v.y, 0));
            for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
                double dx = x + .5 - a.x, dy = y + .5 - a.y;
                double s = (dx * v.y - dy * v.x) / det;
                double t = (dy * u.x - dx * u.y) / det;
                if (s < 0 || s > 1 || t < 0 || t > 1) continue;
                int index = y * SIZE + x;
                double z = a.z + u.z * s + v.z * t;
                if (z <= depth[index]) continue;
                for (int turn = 0; turn < face.turns; turn++) {
                    double previous = s;
                    s = t;
                    t = 1 - previous;
                }
                int color = face.image.getRGB(texel(face.u0 + s * face.du, face.image.getWidth()),
                        texel(face.v0 + t * face.dv, face.image.getHeight()));
                if ((color >>> 24) < 101) continue;
                depth[index] = z;
                pixels[index] = (color & 0xff000000) | channel(color >> 16, face.light) << 16
                        | channel(color >> 8, face.light) << 8 | channel(color, face.light);
            }
        }
        if (Arrays.stream(pixels).noneMatch(p -> p != 0)) throw new IllegalArgumentException("Empty preview");
        return indexed(pixels);
    }

    private static int texel(double uv, int size) {
        return Math.floorMod((int) Math.floor(uv * size / 16), size);
    }

    private static int channel(int color, double light) {
        return Math.min(255, (int) ((color & 255) * light));
    }

    // Only index exact colours. Highly detailed artwork retains its original RGBA values.
    private static BufferedImage indexed(int[] pixels) {
        Map<Integer, Integer> indices = new HashMap<>();
        int[] palette = new int[256];
        byte[] data = new byte[pixels.length];
        for (int i = 0; i < pixels.length; i++) {
            int color = pixels[i];
            Integer index = indices.get(color);
            if (index == null) {
                if (indices.size() == palette.length) {
                    var image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
                    image.setRGB(0, 0, SIZE, SIZE, pixels, 0, SIZE);
                    return image;
                }
                index = indices.size();
                indices.put(color, index);
                palette[index] = color;
            }
            data[i] = index.byteValue();
        }
        var colors = new IndexColorModel(8, indices.size(), palette, 0, true, -1, DataBuffer.TYPE_BYTE);
        var image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_BYTE_INDEXED, colors);
        image.getRaster().setDataElements(0, 0, SIZE, SIZE, data);
        return image;
    }
}
