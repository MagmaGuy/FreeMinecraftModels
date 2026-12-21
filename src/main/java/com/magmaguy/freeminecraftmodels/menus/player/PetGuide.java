package com.magmaguy.freeminecraftmodels.menus.player;

import com.magmaguy.freeminecraftmodels.config.PetsConfig;
import com.magmaguy.freeminecraftmodels.pets.PetManager;
import com.magmaguy.freeminecraftmodels.pets.PetSpecies;
import com.magmaguy.freeminecraftmodels.utils.ModelItemFactory;
import com.magmaguy.freeminecraftmodels.workbench.FurniturePreviews.Size;
import com.magmaguy.magmacore.menus.MenuCanvas;
import com.magmaguy.magmacore.menus.MenuNavigationIcon;
import com.magmaguy.magmacore.util.ChatColorConverter;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;
import static com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu.icon;

/** One encounter per species. The pictured variant must actually live in the suggested biome. */
record PetGuide(PetSpecies species, Example example) {
    private static final Comparator<NamespacedKey> BIOME_ORDER = Comparator
            .comparing((NamespacedKey key) -> !key.getNamespace().equals(NamespacedKey.MINECRAFT))
            .thenComparing(NamespacedKey::toString);

    record Example(String model, List<NamespacedKey> biomes) {}

    static List<PetGuide> in(World world) {
        if (PetsConfig.mode != PetsConfig.Mode.CREATURES || PetsConfig.wildSpawnChance <= 0) return List.of();
        List<PetGuide> guides = new ArrayList<>();
        for (PetSpecies pet : PetManager.get().species()) {
            var wild = pet.wildSpawn();
            if (!wild.enabled() || wild.weight() <= 0 || !wild.allowsWorld(world)
                    || pet.tameChance() <= 0 || pet.tamingFood().isEmpty()) continue;
            var example = example(pet.model(), wild.biomes(), pet.variants());
            if (example != null) guides.add(new PetGuide(pet, example));
        }
        guides.sort(Comparator.comparing(g -> g.species.id()));
        return guides;
    }

    static Example example(String base, Set<NamespacedKey> habitat, List<PetSpecies.Variant> variants) {
        boolean weighted = false;
        for (var variant : variants) {
            if (variant.weight() <= 0) continue;
            weighted = true;
            var possible = habitat.isEmpty() ? variant.biomes() : habitat;
            var biomes = possible.stream().filter(variant::allowsBiome).sorted(BIOME_ORDER).toList();
            if (possible.isEmpty() || !biomes.isEmpty()) return new Example(variant.model(), biomes);
        }
        return weighted ? null : new Example(base, habitat.stream().sorted(BIOME_ORDER).toList());
    }

    private String habitat() {
        if (!example.biomes.isEmpty()) return text("petHabitat", "$biome", biomeName(example.biomes.getFirst()));
        return text(switch (species.wildSpawn().placement()) {
            case GROUND -> "petLand";
            case AIR -> "petAir";
            case WATER -> "petWater";
            case WATER_SURFACE -> "petSurface";
        });
    }

    private static String biomeName(NamespacedKey key) {
        return ModelItemFactory.formatModelName(key.getKey().replace('-', '_').replace('/', '_'));
    }

    void show(PlayerMenu owner, int index, int total, Runnable back, IntConsumer turn) {
        String name = ChatColorConverter.convert(species.name(example.model));
        var food = species.tamingFood().getFirst();
        String first = ModelItemFactory.formatModelName(food.name()).toLowerCase(Locale.ROOT);
        String feed = text("feedAdult", "$food", first);
        if (species.tamingFood().size() == 2) {
            String second = ModelItemFactory.formatModelName(species.tamingFood().get(1).name()).toLowerCase(Locale.ROOT);
            String both = text("feedEither", "$first", first, "$second", second);
            if (MenuCanvas.fits(both, 152)) feed = both;
        }
        var lore = new ArrayList<String>();
        lore.add(habitat());
        var time = species.wildSpawn().time();
        if (time != PetSpecies.TimeOfDay.ANY) lore.add(text(time == PetSpecies.TimeOfDay.DAY ? "petDay" : "petNight"));
        if (example.biomes.size() > 1) {
            var biomes = example.biomes.stream().map(PetGuide::biomeName).distinct().limit(8).toList();
            for (int i = 0; i < biomes.size(); i += 2)
                lore.add(text("petBiome", "$biome", String.join(", ", biomes.subList(i, Math.min(i + 2, biomes.size())))));
        }
        lore.add(feed);
        lore.add(text("petFood", "$food", species.tamingFood().stream()
                .map(item -> ModelItemFactory.formatModelName(item.name())).collect(Collectors.joining(", "))));
        if (species.tameChance() < 1) lore.add(text("petTry"));

        var panel = new PlayerPanel(owner, MenuCanvas.Board.PLAIN, text("wildPets"));
        var portrait = icon(species.icon(), name, lore.toArray(String[]::new));
        panel.button(13, panel.art(portrait, example.model, Size.STANDARD), null);
        panel.canvas.label(96, 7, 152, name, ChatColor.GOLD)
                .label(96, 3, 152, habitat()).label(96, 4, 152, feed);
        panel.button(53, icon(food, feed, lore.toArray(String[]::new)), null);
        panel.nav(45, MenuNavigationIcon.BACK, text("back"), back);
        if (index > 0) panel.nav(48, MenuNavigationIcon.PREVIOUS, text("prev"), () -> turn.accept(index - 1));
        if (index + 1 < total) panel.nav(50, MenuNavigationIcon.NEXT, text("next"), () -> turn.accept(index + 1));
        if (total > 1) {
            panel.canvas.label(96, 5, 28, (index + 1) + "/" + total);
            if (!panel.skin) panel.button(49, icon(Material.PAPER, text("page", "$page", index + 1, "$pages", total)), null);
        }
        panel.show();
    }
}
