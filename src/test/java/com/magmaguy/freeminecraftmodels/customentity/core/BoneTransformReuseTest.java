package com.magmaguy.freeminecraftmodels.customentity.core;

import com.google.gson.Gson;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.customentity.ModeledEntity;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.joml.Quaterniond;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A bone keeps its matrices while nothing that goes into them changes. Whatever does change, on the bone, above it or
 * on the body, must show in the next pass exactly as it does on a model that never had matrices to keep.
 */
class BoneTransformReuseTest {
    @TempDir
    Path directory;
    private final World world = (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "equals" -> proxy == args[0];
                case "hashCode" -> 1;
                default -> throw new UnsupportedOperationException(method.getName());
            });
    private Plugin previousPlugin;
    private String modelId;

    @BeforeEach
    void loadModel() throws Exception {
        previousPlugin = MetadataHandler.PLUGIN;
        MetadataHandler.PLUGIN = (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(),
                new Class<?>[]{Plugin.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getName")) return "FreeMinecraftModels";
                    throw new UnsupportedOperationException(method.getName());
                });
        Path source = directory.resolve("reuse_probe.bbmodel");
        Files.writeString(source, new Gson().toJson(Map.of(
                "meta", Map.of("format_version", "4.5", "model_format", "free"),
                "elements", List.of(),
                "outliner", List.of(bone("body", List.of(0, 8, 0), List.of(0, 15, 0),
                        bone("h_head", List.of(0, 20, -4), List.of(0, 0, 0), bone("ear", List.of(2, 24, -4), List.of(0, 0, 20))),
                        bone("leg", List.of(3, 8, 2), List.of(10, 0, 0), bone("foot", List.of(3, 2, 2), List.of(-10, 5, 0))))))));
        modelId = new FileModelConverter(source.toFile()).getID();
    }

    private static Map<String, Object> bone(String name, List<?> origin, List<?> rotation, Object... children) {
        return Map.of("name", name, "uuid", "bone-" + name, "origin", origin, "rotation", rotation, "children", List.of(children));
    }

    @AfterEach
    void discardModel() {
        FileModelConverter.shutdown();
        MetadataHandler.PLUGIN = previousPlugin;
    }

    /** The model with its location settable, so a pass can be repeated somewhere else. */
    private final class Probe extends ModeledEntity {
        private Location at = new Location(world, 10, 64, 20, 30, 0);

        private Probe() {
            super(modelId, new Location(world, 10, 64, 20, 30, 0));
        }

        @Override
        public Location getLocation() {
            return at.clone();
        }

        @Override
        protected double bodyHeight() {
            return 1.4;
        }

        private Bone bone(String name) {
            return getSkeleton().getBones().stream()
                    .filter(bone -> bone.getBoneBlueprint().getOriginalBoneName().equals(name)).findFirst().orElseThrow();
        }

        /** Where every bone draws one of its points, how it is turned and how big it is. */
        private double[] placed() {
            getSkeleton().transformBones();
            List<Bone> bones = new ArrayList<>(getSkeleton().getBones());
            bones.sort(java.util.Comparator.comparing(bone -> bone.getBoneBlueprint().getBoneName()));
            double[] result = new double[bones.size() * 10];
            double[] part = new double[3];
            for (int i = 0; i < bones.size(); i++) {
                BoneTransforms transforms = bones.get(i).getBoneTransforms();
                transforms.globalPoint(new Vector3f(0.3F, 1.2F, -0.4F), part);
                System.arraycopy(part, 0, result, i * 10, 3);
                transforms.readDrawnScale(part);
                System.arraycopy(part, 0, result, i * 10 + 3, 3);
                Quaterniond rotation = transforms.globalRotation(new Quaterniond());
                result[i * 10 + 6] = rotation.x;
                result[i * 10 + 7] = rotation.y;
                result[i * 10 + 8] = rotation.z;
                result[i * 10 + 9] = rotation.w;
            }
            return result;
        }
    }

    /** Applies the changes one after the other to a model that has settled, and all at once to one that has not. */
    @SafeVarargs
    private void showsAtOnce(Consumer<Probe>... changes) {
        Probe settled = new Probe();
        double[] before = settled.placed();
        for (int applied = 1; applied <= changes.length; applied++) {
            settled.placed();
            changes[applied - 1].accept(settled);
            Probe fresh = new Probe();
            for (int i = 0; i < applied; i++) changes[i].accept(fresh);
            double[] expected = fresh.placed();
            assertArrayEquals(expected, settled.placed(), "after change " + applied);
            assertArrayEquals(expected, settled.placed(), "and it stays, after change " + applied);
            if (applied == 1) assertFalse(java.util.Arrays.equals(before, expected), "the change shows");
        }
    }

    @Test
    void aPoseWrittenToAParentMovesTheBonesUnderIt() {
        showsAtOnce(model -> model.bone("leg").updateAnimationRotation(0.4, -0.2, 0.1),
                model -> model.bone("leg").updateAnimationTranslation(0.1F, 0.2F, 0.3F),
                model -> model.bone("leg").updateAnimationScale(1.5F, 1F, 0.5F),
                model -> model.bone("leg").updateAnimationRotation(0, 0, 0));
    }

    @Test
    void aSolvedRotationComesAndGoes() {
        showsAtOnce(model -> model.bone("leg").setIKRotation(new Vector3f(0.5F, 0.1F, -0.3F)),
                model -> model.bone("leg").setIKRotation(new Vector3f(0.6F, 0.1F, -0.3F)),
                model -> model.bone("leg").clearIKRotation());
    }

    @Test
    void hidingAParentHidesTheBonesUnderItUntilItShowsAgain() {
        showsAtOnce(model -> model.setBoneHidden("body", true), model -> model.setBoneHidden("body", false));
    }

    @Test
    void theBodysTurnSizeLeanAndLiftReachEveryBone() {
        showsAtOnce(model -> model.at.setYaw(-120), model -> model.setScaleModifier(1.7),
                model -> model.setBodyTilt(new Quaterniond().rotationXYZ(0.3, 0.2, -0.5)),
                model -> model.setCenteredOnBody(true), model -> model.setScaleModifier(0.6),
                model -> model.setBodyTilt(null), model -> model.setCenteredOnBody(false));
    }

    @Test
    void theHeadFollowsItsGazeAndItsLookTarget() {
        showsAtOnce(model -> model.getSkeleton().setCurrentHeadYaw(70), model -> model.getSkeleton().setCurrentHeadPitch(-35),
                model -> model.getSkeleton().setLookTarget(new Location(world, 30, 70, 5)),
                // The target stays and the model walks past it: the gaze turns though no bone was posed.
                model -> model.at = new Location(world, 45, 64, 5, 30, 0),
                model -> model.getSkeleton().setLookTarget(null),
                model -> model.bone("body").updateAnimationRotation(0, 0.3, 0));
    }
}
