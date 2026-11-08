package com.nailec.stagetents.furniture;

import com.nailec.stagetents.StageTents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.Mth;
import net.minecraftforge.event.level.ChunkDataEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.Map;

/**
 * Up to 1.1.0 a curtain kept its drop, opening and mode in its block state. Those properties are gone, and the game
 * silently drops unknown properties when it reads a chunk. This reads them from the raw chunk NBT before the block
 * entities are created and writes them into each curtain's block entity tag.
 *
 * <p>Forge posts the load event after the sections are decoded but before a full chunk creates its block entities,
 * and the chunk keeps a reference to the same {@code block_entities} list, so editing those tags in place is enough.
 */
@Mod.EventBusSubscriber(modid = StageTents.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class CurtainMigration {
    private static final String NAME = StageTents.MOD_ID + ":curtain";
    private static final String BE_ID = StageTents.MOD_ID + ":drape";

    private CurtainMigration() {}

    @SubscribeEvent
    public static void onChunkLoad(ChunkDataEvent.Load event) {
        if (migrate(event.getData()) > 0) event.getChunk().setUnsaved(true);
    }

    /** Copies legacy curtain properties into block entity tags. Returns how many curtains it found. */
    public static int migrate(CompoundTag chunk) {
        if (!chunk.contains("sections", Tag.TAG_LIST)) return 0;
        ListTag sections = chunk.getList("sections", Tag.TAG_COMPOUND);
        int cx = chunk.getInt("xPos");
        int cz = chunk.getInt("zPos");
        Map<Long, CompoundTag> found = null;
        for (int s = 0; s < sections.size(); s++) {
            CompoundTag section = sections.getCompound(s);
            CompoundTag states = section.getCompound("block_states");
            ListTag palette = states.getList("palette", Tag.TAG_COMPOUND);
            if (palette.isEmpty()) continue;
            CompoundTag[] legacy = null;
            for (int i = 0; i < palette.size(); i++) {
                CompoundTag entry = palette.getCompound(i);
                if (!NAME.equals(entry.getString("Name"))) continue;
                CompoundTag props = entry.getCompound("Properties");
                if (!props.contains("drop") && !props.contains("open") && !props.contains("mode")) continue;
                if (legacy == null) legacy = new CompoundTag[palette.size()];
                legacy[i] = settings(props);
            }
            if (legacy == null) continue;
            int baseY = section.getByte("Y") * 16;
            long[] data = states.getLongArray("data");
            int bits = palette.size() <= 1 ? 0 : Math.max(4, Mth.ceillog2(palette.size()));
            if (bits > 0 && data.length == 0) continue;
            int perLong = bits == 0 ? 1 : 64 / bits;
            long mask = bits == 0 ? 0 : (1L << bits) - 1;
            for (int i = 0; i < 4096; i++) {
                int index = 0;
                if (bits > 0) {
                    int word = i / perLong;
                    if (word >= data.length) break;
                    index = (int) ((data[word] >>> ((i % perLong) * bits)) & mask);
                }
                if (index >= legacy.length || legacy[index] == null) continue;
                int x = cx * 16 + (i & 15);
                int z = cz * 16 + ((i >> 4) & 15);
                int y = baseY + (i >> 8);
                if (found == null) found = new HashMap<>();
                found.put(key(x, y, z), legacy[index]);
            }
        }
        if (found == null) return 0;
        int count = found.size();

        if (!chunk.contains("block_entities", Tag.TAG_LIST)) chunk.put("block_entities", new ListTag());
        ListTag entities = chunk.getList("block_entities", Tag.TAG_COMPOUND);
        for (int i = 0; i < entities.size(); i++) {
            CompoundTag tag = entities.getCompound(i);
            CompoundTag values = found.remove(key(tag.getInt("x"), tag.getInt("y"), tag.getInt("z")));
            if (values != null && !tag.contains(DrapeBlockEntity.TAG_DROP)) tag.merge(values);
        }
        // A curtain saved without its block entity: give it one carrying the old settings.
        for (Map.Entry<Long, CompoundTag> e : found.entrySet()) {
            long k = e.getKey();
            CompoundTag tag = e.getValue().copy();
            tag.putString("id", BE_ID);
            tag.putInt("x", (int) (k >> 38));
            tag.putInt("y", (int) (k << 52 >> 52));
            tag.putInt("z", (int) (k << 26 >> 38));
            tag.putBoolean("keepPacked", false);
            entities.add(tag);
        }
        return count;
    }

    private static CompoundTag settings(CompoundTag props) {
        CompoundTag out = new CompoundTag();
        out.putInt(DrapeBlockEntity.TAG_DROP, parse(props.getString("drop"), CurtainBlock.DEFAULT_DROP));
        out.putInt(DrapeBlockEntity.TAG_OPEN, parse(props.getString("open"), CurtainBlock.DEFAULT_OPEN));
        out.putString(DrapeBlockEntity.TAG_MODE, CurtainBlock.Mode.byName(props.getString("mode")).getSerializedName());
        return out;
    }

    private static int parse(String s, int fallback) {
        try {
            return s.isEmpty() ? fallback : Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Same packing as {@code BlockPos.asLong}: 26 bits x, 26 bits z, 12 bits y. */
    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }
}
