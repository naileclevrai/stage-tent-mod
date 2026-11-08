package com.nailec.stagetents.furniture;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.RandomAccessFile;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * Dev only: runs {@link CurtainMigration} on every chunk of a world's region files, read only, and reports what it
 * would write. {@code ./gradlew checkCurtainMigration -PworldDir=run/saves/New World}. Several worlds can be given,
 * separated by '|'.
 */
public final class CurtainMigrationCheck {
    public static void main(String[] args) throws Exception {
        for (String world : args[0].split(Pattern.quote("|"))) {
            System.out.println("== " + world);
            check(world);
        }
    }

    private static void check(String world) throws Exception {
        File region = new File(world, "region");
        File[] files = region.listFiles((d, n) -> n.endsWith(".mca"));
        if (files == null) {
            System.out.println("  no region folder");
            return;
        }
        int chunks = 0, withCurtains = 0, curtains = 0, matched = 0, added = 0, samples = 0;
        for (File f : files) {
            try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
                if (raf.length() < 8192) continue;
                for (int i = 0; i < 1024; i++) {
                    raf.seek(i * 4L);
                    int loc = raf.readInt();
                    if (loc == 0) continue;
                    long off = (loc >>> 8) * 4096L;
                    if (off + 5 > raf.length()) continue;
                    raf.seek(off);
                    int len = raf.readInt();
                    int type = raf.readByte();
                    if (len <= 1 || off + 4 + len > raf.length()) continue;
                    byte[] buf = new byte[len - 1];
                    raf.readFully(buf);
                    var in = new ByteArrayInputStream(buf);
                    DataInputStream data = new DataInputStream(type == 1 ? new GZIPInputStream(in)
                            : type == 2 ? new InflaterInputStream(in) : in);
                    CompoundTag chunk = NbtIo.read(data);
                    chunks++;
                    int before = chunk.getList("block_entities", Tag.TAG_COMPOUND).size();
                    int n = CurtainMigration.migrate(chunk);
                    if (n == 0) continue;
                    withCurtains++;
                    curtains += n;
                    ListTag bes = chunk.getList("block_entities", Tag.TAG_COMPOUND);
                    added += bes.size() - before;
                    for (int k = 0; k < bes.size(); k++) {
                        CompoundTag t = bes.getCompound(k);
                        if (!t.contains(DrapeBlockEntity.TAG_DROP)) continue;
                        if (k < before) {
                            matched++;
                            if (!t.getString("id").endsWith(":drape")) {
                                System.out.println("  WRONG id at " + t.getInt("x") + "," + t.getInt("y") + "," + t.getInt("z") + ": " + t.getString("id"));
                            }
                        }
                        if (samples++ < 3) System.out.println("  " + t);
                    }
                }
            }
        }
        System.out.printf("  chunks %d, with curtains %d, curtains %d, block entities matched %d, added %d%n",
                chunks, withCurtains, curtains, matched, added);
    }
}
