package org.lunaris.dolby.info;

import java.io.IOException;

/**
 * 读 MP4 里 AC-4 音轨的 dac4（ETSI TS 103 190-2 附录 E.6），分出两类全景声：
 *
 * - IMS（沉浸式立体声）：只有一个双声道子流，全景声在制作时已做成耳机用的双耳声，
 *   dac4 里对应的节目版本 b_pre_virtualized = 1（例如 QQ音乐 的 Cruel Summer）。
 *   解码器把它当没有对象的流，只出 2 声道；通知里写“AC4 IMS”。
 * - A-JOC：按对象编码，传几路下混、还原出 N 个对象（例如 Salt、QQ音乐 的 Perfect：7 路还原 20 个）。
 *   解码器按对象渲染到 7.1.4；通知里写“AC4 A-JOC”和对象数。
 */
public final class Ac4Dsi {
    private Ac4Dsi() { }

    /** 按位置读文件 */
    public interface In {
        int read(long pos, byte[] buf, int off, int len) throws IOException;
    }

    private static final int MAX_MOOV = 8 << 20;

    /** 找 moov 里的 dac4，返回它的内容（不含 8 字节头）；没有就是 null */
    public static byte[] find(In in, long size) throws IOException {
        byte[] h = new byte[16];
        long pos = 0;
        while (pos + 8 <= size) {
            if (!full(in, pos, h, 8)) return null;
            long len = u32(h, 0);
            int hd = 8;
            if (len == 1) {
                if (!full(in, pos + 8, h, 8)) return null;
                len = u32(h, 0) << 32 | u32(h, 4);
                hd = 16;
                if (!full(in, pos, h, 8)) return null;
            } else if (len == 0) {
                len = size - pos;
            }
            if (len < hd) return null;
            if (h[4] == 'm' && h[5] == 'o' && h[6] == 'o' && h[7] == 'v') {
                long n = Math.min(len - hd, Math.min(size - pos - hd, MAX_MOOV));
                byte[] m = new byte[(int) n];
                if (!full(in, pos + hd, m, m.length)) return null;
                return inside(m);
            }
            pos += len;
        }
        return null;
    }

    /** 在一段 moov 里找 dac4 盒子 */
    static byte[] inside(byte[] m) {
        for (int i = 4; i + 4 <= m.length; i++) {
            if (m[i] != 'd' || m[i + 1] != 'a' || m[i + 2] != 'c' || m[i + 3] != '4') continue;
            long len = u32(m, i - 4);
            if (len < 8 || i - 4 + len > m.length) continue;
            byte[] d = new byte[(int) len - 8];
            System.arraycopy(m, i + 4, d, 0, d.length);
            return d;
        }
        return null;
    }

    /** 解析结果：ims 有预虚拟化节目版本；objects 是 A-JOC 还原出的对象数（各节目版本里最多的，0 表示不是 A-JOC） */
    public static final class Info {
        public boolean ims;
        public int objects;
    }

    /** dac4 里有预虚拟化（耳机双耳声）的节目版本，就是 IMS；读不懂一律当不是 */
    public static boolean ims(byte[] d) {
        return parse(d).ims;
    }

    /** 读不懂的部分一律当没有：返回到出错为止读出来的 */
    public static Info parse(byte[] d) {
        Info info = new Info();
        if (d == null) return info;
        try {
            Bits b = new Bits(d);
            int ver = b.r(3), bsv = b.r(7);
            b.r(1); b.r(4);
            int npres = b.r(9);
            if (ver != 1) return info;
            if (bsv > 1 && b.r(1) == 1) {
                b.r(16);
                if (b.r(1) == 1) b.skip(128);
            }
            bitrate(b);
            b.align();
            for (int k = 0; k < npres; k++) {
                int pv = b.r(8), pb = b.r(8);
                if (pb == 255) pb += b.r(16);
                int start = b.pos;
                if ((pv == 1 || pv == 2) && presentation(b, info)) info.ims = true;
                b.pos = start + pb * 8;
            }
        } catch (IndexOutOfBoundsException e) {
            return info;
        }
        return info;
    }

    private static void bitrate(Bits b) {
        b.r(2); b.skip(32); b.skip(32);
    }

    /** 读一个节目版本，A-JOC 对象数记进 info，返回 b_pre_virtualized */
    private static boolean presentation(Bits b, Info info) {
        int cfg = b.r(5);
        if (cfg == 6) return false;
        b.r(3);                                  // mdcompat
        if (b.r(1) == 1) b.r(5);                 // presentation_id
        b.r(2); b.r(2); b.r(5); b.r(10);
        if (b.r(1) == 1) {                       // 按声道编码
            int cm = b.r(5);
            if (cm >= 11 && cm <= 14) { b.r(1); b.r(2); }
            b.r(24);
        }
        if (b.r(1) == 1 && b.r(1) == 1) b.r(2);  // core differs
        if (b.r(1) == 1) {                       // 过滤器
            b.r(1);
            b.skip(8 * b.r(8));
        }
        if (cfg == 0x1f) {
            group(b, info);
        } else {
            b.r(1);
            int n = cfg <= 2 ? 2 : cfg <= 4 ? 3 : cfg == 5 ? b.r(3) + 2 : 0;
            for (int i = 0; i < n; i++) group(b, info);
        }
        return b.r(1) == 1;
    }

    private static void group(Bits b, Info info) {
        b.r(1); b.r(1);
        int cc = b.r(1), n = b.r(8);
        for (int i = 0; i < n; i++) {
            b.r(2);
            if (b.r(1) == 1) b.r(5);
            if (cc == 1) {
                b.r(24);
            } else {
                if (b.r(1) == 1) {               // A-JOC
                    if (b.r(1) == 0) b.r(4);
                    info.objects = Math.max(info.objects, b.r(6) + 1);
                }
                b.r(4);
            }
        }
        if (b.r(1) == 1) {
            b.r(3);
            if (b.r(1) == 1) b.skip(8 * b.r(6));
        }
    }

    private static boolean full(In in, long pos, byte[] buf, int len) throws IOException {
        int got = 0;
        while (got < len) {
            int n = in.read(pos + got, buf, got, len - got);
            if (n <= 0) return false;
            got += n;
        }
        return true;
    }

    private static long u32(byte[] b, int i) {
        return (b[i] & 0xffL) << 24 | (b[i + 1] & 0xff) << 16 | (b[i + 2] & 0xff) << 8 | (b[i + 3] & 0xff);
    }

    private static final class Bits {
        final byte[] d;
        int pos;

        Bits(byte[] d) { this.d = d; }

        int r(int n) {
            int v = 0;
            for (int i = 0; i < n; i++, pos++)
                v = v << 1 | (d[pos >> 3] >> (7 - (pos & 7)) & 1);
            return v;
        }

        void skip(int n) {
            if (pos + n > d.length * 8) throw new IndexOutOfBoundsException();
            pos += n;
        }

        void align() { pos = (pos + 7) & ~7; }
    }
}
