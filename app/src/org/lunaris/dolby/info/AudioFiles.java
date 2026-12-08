package org.lunaris.dolby.info;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 从“开着的音频文件”里挑出正在放的那个。不依赖安卓类，可以在电脑上测试。 */
public final class AudioFiles {
    private AudioFiles() {}

    public static final class Entry {
        public int pid, fd;
        public long inode, size, pos;
        String key() { return pid + " " + fd + " " + inode; }
    }

    /** 每行：进程 描述符 编号 大小 读到哪里 */
    public static List<Entry> parse(String text) {
        List<Entry> out = new ArrayList<>();
        for (String line : text.split("\n")) {
            String[] f = line.trim().split(" ");
            if (f.length != 5) continue;
            try {
                Entry e = new Entry();
                e.pid = Integer.parseInt(f[0]);
                e.fd = Integer.parseInt(f[1]);
                e.inode = Long.parseLong(f[2]);
                e.size = Long.parseLong(f[3]);
                e.pos = Long.parseLong(f[4]);
                out.add(e);
            } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    /**
     * 只有一个不同的 inode 就是它（同一文件开了几个描述符只算一个）；有好几个时，
     * 看哪个在往前读（按 进程+描述符+inode 对上次的记录）；恰好一个在动是它，
     * 否则不猜——绝不退回到上次的选择。
     *
     * @param app       播放应用的进程号
     * @param systemPid 系统播放服务的进程号（拆轨记录第一行的那个）；<=0 表示不许借用。
     *                  应用自己没开文件时，只看这个进程开的，别的 mediaextractor 进程的不碰。
     */
    public static Entry pick(List<Entry> now, List<Entry> before, int app, int systemPid) {
        List<Entry> c = new ArrayList<>();
        for (Entry e : now) if (e.pid == app) c.add(e);
        if (c.isEmpty() && systemPid > 0) {
            for (Entry e : now) if (e.pid == systemPid) c.add(e);
        }
        if (c.isEmpty()) return null;
        Set<Long> inodes = new HashSet<>();
        for (Entry e : c) inodes.add(e.inode);
        if (inodes.size() == 1) return c.get(0);
        Set<Long> moved = new HashSet<>();
        for (Entry e : c) {
            for (Entry b : before) {
                if (b.key().equals(e.key()) && b.pos != e.pos) { moved.add(e.inode); break; }
            }
        }
        if (moved.size() != 1) return null;
        long want = moved.iterator().next();
        for (Entry e : c) if (e.inode == want) return e;
        return null;
    }
}
