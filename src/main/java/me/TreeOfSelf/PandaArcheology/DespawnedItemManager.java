package me.TreeOfSelf.PandaArcheology;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.component.ItemLore;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class DespawnedItemManager {
    private final List<ItemStack> despawnedItems = new ArrayList<>();
    private final List<String> despawnedItemsOwners = new ArrayList<>();
    private final List<Long> despawnedItemsTimes = new ArrayList<>();

    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "PandaArchaeology save");
        t.setDaemon(true);
        return t;
    });

    private final Path dataFile;
    private final HolderLookup.Provider registries;

    public DespawnedItemManager(Path worldSavePath, HolderLookup.Provider registries) {
        this.dataFile = worldSavePath.resolve("despawned_items.dat");
        this.registries = registries;
        if (dataFile.toFile().exists()) loadFrom(dataFile);
        importPending(worldSavePath.resolve("despawned_items_import.dat"));
    }

    // One-time import: a file in the pool's own format is added whole (no item limit), then renamed so it never loads twice
    private void importPending(Path importFile) {
        if (!importFile.toFile().exists()) return;
        int added = loadFrom(importFile);
        save();
        try {
            Files.move(importFile, importFile.resolveSibling("despawned_items_import.dat.imported-" + System.currentTimeMillis()));
        } catch (IOException e) {
            throw new RuntimeException("Imported " + added + " items but could not rename " + importFile + ": remove it before the next start", e);
        }
        PandaArcheology.LOGGER.info("Imported {} items into the despawned item pool", added);
    }

    // uncappedItems (config): item ids or #tags that never count toward itemLimit; named/lore items per config
    static boolean skipsLimit(ItemStack item) {
        String id = BuiltInRegistries.ITEM.getKey(item.getItem()).toString();
        for (String entry : PandaArcheology.uncappedItems) {
            if (entry.startsWith("#")) {
                Identifier tag = Identifier.tryParse(entry.substring(1));
                if (tag != null && item.is(TagKey.create(Registries.ITEM, tag))) return true;
            } else if (entry.equals(id)) {
                return true;
            }
        }
        if (PandaArcheology.keepAllNamed && item.has(DataComponents.CUSTOM_NAME)) return true;
        if (PandaArcheology.keepAllLore) {
            ItemLore lore = item.get(DataComponents.LORE);
            if (lore != null && !lore.lines().isEmpty()) return true;
        }
        return false;
    }

    public void addItem(ItemStack item, String string) {
        if (skipsLimit(item)) {
            despawnedItems.add(item);
            despawnedItemsOwners.add(string);
            despawnedItemsTimes.add(System.currentTimeMillis());
            return;
        }
        int occurences = 0;
        for (ItemStack despawnedItem : despawnedItems) {
            if (despawnedItem.getItem() == item.getItem()) occurences++;
        }

        if (occurences < PandaArcheology.itemLimit || PandaArcheology.itemLimit == 0) {
            despawnedItems.add(item);
            despawnedItemsOwners.add(string);
            despawnedItemsTimes.add(System.currentTimeMillis());
        }
    }

    public itemData getItem(RandomSource random) {
        int index = random.nextInt(despawnedItems.size());
        itemData data = new itemData(despawnedItems.remove(index), despawnedItemsOwners.remove(index), despawnedItemsTimes.remove(index));
        // Save now: the found item can be stored in a chunk that saves before the next autosave,
        // and a crash would then leave it in both places
        saveAsync();
        return data;
    }

    public int itemLength() {
        return despawnedItems.size();
    }

    public void save() {
        CompoundTag compound = encode(despawnedItems, despawnedItemsOwners, despawnedItemsTimes);
        try {
            WRITER.submit(() -> write(compound)).get();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    // Copies the pool here and encodes on WRITER: encoding thousands of items on every find lagged the server thread.
    // Stack copies are cheap, and a later find can hand one of these stacks to a player while WRITER still encodes.
    private void saveAsync() {
        List<ItemStack> items = new ArrayList<>(despawnedItems.size());
        for (ItemStack stack : despawnedItems) items.add(stack.copy());
        List<String> owners = new ArrayList<>(despawnedItemsOwners);
        List<Long> times = new ArrayList<>(despawnedItemsTimes);
        WRITER.execute(() -> write(encode(items, owners, times)));
    }

    private CompoundTag encode(List<ItemStack> items, List<String> owners, List<Long> times) {
        CompoundTag compound = new CompoundTag();
        ListTag nbtList = new ListTag();
        ListTag nbtListOwners = new ListTag();
        ListTag nbtListTimes = new ListTag();
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);

        for (int x = 0; x < items.size(); x++) {
            try {
                Tag encoded = ItemStack.CODEC.encodeStart(ops, items.get(x)).getOrThrow();
                nbtList.add(encoded);
                nbtListOwners.add(StringTag.valueOf(owners.get(x)));
                long[] tempArray = new long[1];
                tempArray[0] = times.get(x);
                nbtListTimes.add(new LongArrayTag(tempArray));
            } catch (Exception ignored) {
            }
        }

        compound.put("DespawnedItems", nbtList);
        compound.put("DespawnedOwners", nbtListOwners);
        compound.put("DespawnedTimes", nbtListTimes);
        return compound;
    }

    // Only ever runs on WRITER, so an older snapshot never lands after a newer one
    private void write(CompoundTag compound) {
        try {
            Path tmp = dataFile.resolveSibling(dataFile.getFileName() + ".tmp");
            NbtIo.writeCompressed(compound, tmp);
            Files.move(tmp, dataFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private int loadFrom(Path file) {
        int added = 0;
        try {
            CompoundTag compound = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            Optional<ListTag> nbtList = compound.getList("DespawnedItems");
            Optional<ListTag> nbtListOwners = compound.getList("DespawnedOwners");
            Optional<ListTag> nbtListTimes = compound.getList("DespawnedTimes");

            if (nbtList.isEmpty() || nbtListOwners.isEmpty() || nbtListTimes.isEmpty()) {
                return 0;
            }

            ListTag items = nbtList.get();
            ListTag owners = nbtListOwners.get();
            ListTag times = nbtListTimes.get();

            for (int i = 0; i < items.size(); i++) {
                try {
                    Optional<CompoundTag> optCompound = items.getCompound(i);
                    if (optCompound.isEmpty()) {
                        continue;
                    }
                    CompoundTag thisItem = optCompound.get();
                    DataResult<Pair<ItemStack, Tag>> item = ItemStack.CODEC.decode(registries.createSerializationContext(NbtOps.INSTANCE), thisItem);
                    ItemStack loadedStack = item.getOrThrow().getFirst();

                    // Names are never decoded from JSON: an anvil name like {"text":..} would get its formatting back
                    if (loadedStack.has(DataComponents.LORE)) {
                        ItemLore lore = loadedStack.get(DataComponents.LORE);
                        if (lore != null && !lore.lines().isEmpty()) {
                            List<Component> newLoreLines = new ArrayList<>();
                            for (Component line : lore.lines()) {
                                Component newLine = line;
                                if (line.getString().startsWith("{")) {
                                    try {
                                        JsonElement jsonElement = JsonParser.parseString(line.getString());
                                        DataResult<Pair<Component, JsonElement>> result = ComponentSerialization.CODEC.decode(registries.createSerializationContext(JsonOps.INSTANCE), jsonElement);
                                        newLine = result.getOrThrow().getFirst();
                                    } catch (Exception ignored) {
                                    }
                                }
                                newLoreLines.add(newLine);
                            }
                            loadedStack.set(DataComponents.LORE, new ItemLore(newLoreLines));
                        }
                    }

                    despawnedItems.add(loadedStack);
                    despawnedItemsOwners.add(owners.getStringOr(i, ""));
                    Optional<long[]> timeOpt = times.getLongArray(i);
                    if (timeOpt.isPresent() && timeOpt.get().length > 0) {
                        despawnedItemsTimes.add(timeOpt.get()[0]);
                    } else {
                        despawnedItemsTimes.add(0L);
                    }
                    added++;
                } catch (Exception e) {
                    PandaArcheology.LOGGER.info("Skipping despawned item at index {} due to error: {}", i, e.getMessage());
                }
            }

        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        return added;
    }

    public static class itemData {
        public ItemStack item;
        public String owner;
        public long time;

        itemData(ItemStack item, String owner, long time) {
            this.item = item;
            this.owner = owner;
            this.time = time;
        }
    }
}
