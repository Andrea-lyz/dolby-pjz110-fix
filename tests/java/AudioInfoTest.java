import org.lunaris.dolby.info.*;
import java.nio.file.*;
import java.util.*;

/** 用手机上录下的音频状态文字，检查解析和通知文字。用法见 tests/run.py。 */
public class AudioInfoTest {
    static int ok, bad;

    static void eq(String what, Object got, Object want) {
        if (Objects.equals(got, want)) ok++;
        else { bad++; System.out.println("不对  " + what + "：得到 " + got + "，应为 " + want); }
    }

    /** 一行大约有几个汉字宽，按真机截图估。 */
    static double width(String l) {
        double w = 0;
        for (char c : l.toCharArray()) w += c == ' ' ? 0.27 : c == '（' || c == '）' ? 0.6 : c == '→' ? 0.9 : c < 0x2000 ? 0.52 : 1;
        return w;
    }

    static String read(String f) throws Exception { return new String(Files.readAllBytes(Paths.get(f)), "UTF-8"); }

    /** 没有录音文件时用的小样本：字段和顺序与真机一致。 */
    static String thread(String name, int type, String kind, String rate, String hal, String mask, String dev, boolean dap, String... tracks) {
        StringBuilder b = new StringBuilder("Output thread 0xb4000079ce838900, name " + name + ", tid 4582, type " + type + " (" + kind + "):\n");
        b.append("  Standby: no\n  Sample rate: " + rate + " Hz\n  HAL format: " + hal + " (X)\n  Channel mask: " + mask + " (front)\n  Output devices: " + dev + " (Y)\n");
        if (dap) b.append("    1 effects:\n      - name: DAP\n");
        b.append("  Tracks of which are active\n");
        for (String t : tracks) b.append(t).append('\n');
        b.append("  Local log:\n   12-03 04:00:00 AT::add (0x1)     59    yes   20632/  10390     201      41 A  0x000 00000001 00000003  48000  3   1  2   -26\n");
        return b.toString();
    }

    static String track(int pid, int uid, String format, String mask, int rate, int usage, String vol) {
        return String.format("     59    yes   %d/ %d     201      41 A  0x000 %s %s  %d  3   %d  2   %s  0   0 ", pid, uid, format, mask, rate, usage, vol);
    }

    static byte[] hex(String h) {
        byte[] b = new byte[h.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(h.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    static byte[] cat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        byte[] r = new byte[n];
        int o = 0;
        for (byte[] p : parts) { System.arraycopy(p, 0, r, o, p.length); o += p.length; }
        return r;
    }

    static byte[] box(String type, byte[] body) {
        int n = 8 + body.length;
        byte[] h = {(byte) (n >> 24), (byte) (n >> 16), (byte) (n >> 8), (byte) n, (byte) type.charAt(0), (byte) type.charAt(1), (byte) type.charAt(2), (byte) type.charAt(3)};
        return cat(h, body);
    }

    static AudioDump.Playing one(String dump) { return AudioDump.main(AudioDump.parse(dump)); }

    public static void main(String[] a) throws Exception {
        // 1. 12 声道 E-AC3 走空间音频
        AudioDump.Playing p = one(thread("AudioOut_5D", 7, "SPATIALIZER", "48000", "0x6", "0x00000003", "0x80", true, track(20632, 10390, "00000005", "0002D63F", 48000, 1, "-26")));
        eq("12 声道", AudioDump.channels(p.mask), 12);
        eq("12 声道写法", AudioNames.channels(p.mask), "12（7.1.4）");
        eq("空间音频线程", p.threadType, 7);
        eq("有杜比音效", p.dap, true);
        AudioText t = AudioText.of(p, "c2.dolby.eac3.decoder.eac3-joc", null, "蓝牙耳机", "LDAC 24bit/96kHz", "2", true, "播放器");
        eq("标题", t.title, "E-AC3 JOC · 12 声道 · 48kHz");
        eq("声道行", t.lines.get(2), "声道：12（7.1.4） → 空间音频 → 2");
        eq("码率行", t.lines.get(3), "码率：读不到（多为在线播放）");
        // 1b. 双声道 AC4 从空间音频的输出经过，但没被处理（真机 2026-12-03：标记 1，系统的活动数 0）
        p = one(thread("AudioOut_CD", 7, "SPATIALIZER", "192000", "0x6", "0x00000003", "0x80", false, track(29607, 10678, "00000001", "00000003", 48000, 1, "-1.5")));
        t = AudioText.of(p, "c2.dolby.ac4.decoder", null, "蓝牙耳机", "LHDC V5 24bit/192kHz", "1", true, "播放器");
        eq("没处理：声道行", t.lines.get(2), "声道：2（立体声）");
        eq("没处理：处理行", t.lines.get(6), "处理：杜比未作用 · 空间音频未处理");
        eq("没处理：摘要", t.summary, "蓝牙耳机 · 输出 24bit");
        t = AudioText.of(p, "c2.dolby.ac4.decoder", null, "蓝牙耳机", null, "2", true, "播放器");
        eq("双声道在处理：声道行", t.lines.get(2), "声道：2（立体声） → 空间音频 → 2");
        // 2. 本地 AC4：系统解码器 + 文件信息
        p = one(thread("AudioOut_25", 0, "MIXER", "48000", "0x6", "0x00000003", "0x2", true, track(20632, 10390, "00000001", "00000003", 48000, 1, "-26")));
        AudioText.Source s = new AudioText.Source();
        s.kind = "AC4"; s.channels = 2; s.rate = 48000; s.bitrate = 256000;
        t = AudioText.of(p, "c2.dolby.ac4.decoder", s, "手机扬声器", null, "0", true, "播放器");
        eq("AC4 标题", t.title, "AC4 · 2 声道 · 48kHz");
        eq("AC4 解码器", t.lines.get(1), "解码器：AC4（杜比解码器）");
        eq("AC4 码率", t.lines.get(3), "码率：256 kbps");
        eq("AC4 位深", t.lines.get(4), "位深：播放 16bit → 输出 24bit");
        eq("杜比开", t.lines.get(6), "处理：杜比开");
        // 2b. AC4 解成 12 声道走空间音频：文件头写的 2 不显示（截图 2026-12-06：曾显示“2 → 12（7.1.4）”）
        AudioDump.Playing p12 = one(thread("AudioOut_B5", 7, "SPATIALIZER", "192000", "0x6", "0x00000003", "0x80", false, track(20632, 10390, "00000001", "0002D63F", 48000, 1, "-1.5")));
        eq("AC4 12 声道：声道行", AudioText.of(p12, "c2.dolby.ac4.decoder", s, "蓝牙耳机", null, "2", true, "播放器").lines.get(2), "声道：12（7.1.4） → 空间音频 → 2");
        // 2c. AC4 IMS：dac4 里有预虚拟化的节目版本（QQ音乐 下载的 Cruel Summer，2026-12-06 解出）
        byte[] ims = hex("20ba02400000001fffffffe0020ff880000042000002501000000308c0010ff88000004200000250100000030080");
        byte[] plain = hex("20ba01400000001fffffffe0010ff88000004200000250100000030080");   // 同一个去掉 IMS 版本，只剩普通立体声
        eq("dac4：IMS", Ac4Dsi.ims(ims), true);
        eq("dac4：普通立体声不是 IMS", Ac4Dsi.ims(plain), false);
        eq("dac4：截断不是 IMS", Ac4Dsi.ims(Arrays.copyOf(ims, 14)), false);
        eq("dac4：空", Ac4Dsi.ims(null), false);
        byte[] mp4 = box("ftyp", new byte[8]);
        byte[] moov = box("moov", box("trak", cat(new byte[]{'a', 'c', '-', '4'}, new byte[28], box("dac4", ims))));
        byte[] file = cat(mp4, box("free", new byte[5]), moov);
        Ac4Dsi.In in = (pos, buf, off, len) -> {
            int n = (int) Math.min(len, file.length - pos);
            if (n <= 0) return -1;
            System.arraycopy(file, (int) pos, buf, off, n);
            return n;
        };
        eq("dac4：从 MP4 里找到", Arrays.equals(Ac4Dsi.find(in, file.length), ims), true);
        eq("dac4：没有 moov", Ac4Dsi.find(in, mp4.length), null);
        AudioText.Source si = new AudioText.Source();
        si.kind = "AC4 IMS"; si.channels = 2; si.rate = 48000;
        AudioDump.Playing pi = one(thread("AudioOut_10D", 7, "SPATIALIZER", "192000", "0x6", "0x00000003", "0x80", false, track(19307, 10619, "00000001", "00000003", 48000, 1, "-1.5")));
        AudioText ti = AudioText.of(pi, "c2.dolby.ac4.decoder", si, "OPPO Enco X3", "LHDC V5 24bit/192kHz", "1", true, "QQ音乐");
        eq("IMS 标题", ti.title, "AC4 IMS · 2 声道 · 48kHz");
        eq("IMS 解码器", ti.lines.get(1), "解码器：AC4 IMS（杜比解码器）");
        eq("IMS 声道行", ti.lines.get(2), "声道：2（立体声）");
        // 2c'. Amazon：没有文件可读，杜比 AC4 解码器第一帧判成没有对象 -> 也标 AC4 IMS；Amazon 自己重采样到 192kHz
        AudioDump.Playing pa = one(thread("AudioOut_10D", 7, "SPATIALIZER", "192000", "0x6", "0x00000003", "0x80", false, track(377, 10390, "00000005", "00000003", 192000, 1, "-1.5")));
        AudioText tam = AudioText.of(pa, "c2.dolby.ac4.decoder", AudioText.orDecoderIms(null, "c2.dolby.ac4.decoder", true), "OPPO Enco X3", null, "1", true, "Amazon Music");
        eq("Amazon IMS 标题", tam.title, "AC4 IMS · 2 声道 · 192kHz");
        eq("Amazon IMS 解码器", tam.lines.get(1), "解码器：AC4 IMS（杜比解码器）");
        eq("读到了文件就以文件为准", AudioText.orDecoderIms(si, "c2.dolby.ac4.decoder", true), si);
        eq("解码器没判成没对象：不标", AudioText.orDecoderIms(null, "c2.dolby.ac4.decoder", false), null);
        eq("不是 AC4 解码器：不标", AudioText.orDecoderIms(null, "c2.android.flac.decoder", true), null);
        eq("AC4 判断：在解码的都没对象", AudioDump.ac4NoObjects("ac4 1 1 1\n"), true);
        eq("AC4 判断：有一个有对象或不知道", AudioDump.ac4NoObjects("ac4 2 1 1\n"), false);
        eq("AC4 判断：没在解码", AudioDump.ac4NoObjects("ac4 0 1 0\n"), false);
        eq("AC4 判断：旧的三项回答", AudioDump.ac4NoObjects("ac4 1 1\n"), false);
        eq("AC4 判断：乱码", AudioDump.ac4NoObjects("ac4 x 1 1\n"), false);
        // 2c''. 头部追踪页：AC4 在不在解码缓存着问（小程序最多看 1.2 秒、一次只答一个）
        {
            int[] asked = {0};
            String[] reply = {"ac4 0 1 0\n"};
            Ac4Probe probe = new Ac4Probe(6000);
            java.util.List<String> amzAc4 = java.util.Arrays.asList("c2.dolby.ac4.decoder");
            java.util.List<String> flac = java.util.Arrays.asList("c2.android.flac.decoder");
            Ac4Probe.Asker ask = () -> { asked[0]++; return reply[0]; };
            eq("缓存：没有 AC4 不问", probe.filter(flac, "k1", 0, ask), flac);
            eq("缓存：没有 AC4 不问（次数）", asked[0], 0);
            eq("缓存：备着的 AC4 去掉（普通歌曲显示 PCM）", probe.filter(amzAc4, "k1", 0, ask), java.util.Collections.emptyList());
            reply[0] = "ac4 1 1 1\n";
            eq("缓存：同一份名单 6 秒内不重问", probe.filter(amzAc4, "k1", 5999, ask).isEmpty() && asked[0] == 1, true);
            eq("缓存：名单变了马上重问", probe.filter(amzAc4, "k2", 6000 - 1, ask), amzAc4);
            eq("缓存：判成没对象", probe.noObjects(), true);
            reply[0] = "ac4 0 1 0\n";
            eq("缓存：过了 6 秒重问", probe.filter(amzAc4, "k2", 12000, ask).isEmpty() && asked[0] == 3 && !probe.noObjects(), true);
            Ac4Probe.Asker broken = () -> { throw new java.io.IOException("x"); };
            eq("缓存：问不到就留着 AC4", new Ac4Probe(6000).filter(amzAc4, "k", 0, broken), amzAc4);
        }
        // 2d. AC4 A-JOC：7 路下混还原 20 个对象（QQ音乐 的 Ed Sheeran - Perfect [mqms2]，2026-12-07 解出；Salt 那首同样结构）
        byte[] ajoc = hex("20ba01400000001fffffffe0010bfc8000000802264d2000c0");
        Ac4Dsi.Info ia = Ac4Dsi.parse(ajoc), ii = Ac4Dsi.parse(ims);
        eq("dac4：A-JOC 对象数", ia.objects, 20);
        eq("dac4：A-JOC 不是 IMS", ia.ims, false);
        eq("dac4：IMS 没有对象", ii.objects, 0);
        eq("dac4：截断的 A-JOC 不报对象", Ac4Dsi.parse(Arrays.copyOf(ajoc, 13)).objects, 0);
        AudioText.Source sa = new AudioText.Source();
        sa.kind = "AC4 A-JOC"; sa.objects = 20; sa.channels = 21; sa.rate = 48000;
        AudioText ta = AudioText.of(p12, "c2.dolby.ac4.decoder", sa, "OPPO Enco X3", "LHDC V5 24bit/192kHz", "2", true, "Salt");
        eq("A-JOC 标题", ta.title, "AC4 A-JOC · 12 声道 · 48kHz");
        eq("A-JOC 解码器", ta.lines.get(1), "解码器：AC4 A-JOC（杜比解码器）");
        eq("A-JOC 声道行", ta.lines.get(2), "声道：20 对象 → 7.1.4 → 空间音频 → 2");
        eq("A-JOC 声道行一行放得下", width(ta.lines.get(2)) <= 18.0, true);
        // AC4_IMS=1：IMS 放进 7.1.4 的前左右交给空间音频（QQ音乐 读得到文件；Amazon 靠解码器判断）
        AudioText.Source sq = new AudioText.Source();
        sq.kind = "AC4 IMS"; sq.channels = 2; sq.rate = 48000;
        AudioText tq = AudioText.of(p12, "c2.dolby.ac4.decoder", sq, "OPPO Enco X3", "LHDC V5 24bit/192kHz", "2", true, "QQ音乐");
        eq("IMS 交给空间音频：标题", tq.title, "AC4 IMS · 12 声道 · 48kHz");
        eq("IMS 交给空间音频：声道行", tq.lines.get(2), "声道：2 → 7.1.4 → 空间音频 → 2");
        AudioText tz = AudioText.of(p12, "c2.dolby.ac4.decoder", AudioText.orDecoderIms(null, "c2.dolby.ac4.decoder", true), "OPPO Enco X3", null, "2", true, "Amazon Music");
        eq("IMS 交给空间音频（读不到文件）：声道行", tz.lines.get(2), "声道：2 → 7.1.4 → 空间音频 → 2");
        eq("IMS 原样双声道：声道行不变", AudioText.of(pi, "c2.dolby.ac4.decoder", sq, "OPPO Enco X3", null, "1", true, "QQ音乐").lines.get(2), "声道：2（立体声）");
        AudioText.Source e = new AudioText.Source();
        e.kind = "FLAC"; e.channels = 6; e.rate = 48000;
        AudioDump.Playing p2 = one(thread("AudioOut_25", 0, "MIXER", "48000", "0x6", "0x00000003", "0x2", true, track(20632, 10390, "00000001", "00000003", 48000, 1, "-26")));
        eq("别的格式文件声道仍显示", AudioText.of(p2, null, e, "手机扬声器", null, "0", true, "播放器").lines.get(2), "声道：6 → 2（立体声）");
        eq("杜比开带场景", AudioText.of(p, "c2.dolby.ac4.decoder", s, "手机扬声器", null, "0", true, "播放器", "音乐").lines.get(6), "处理：杜比开（音乐）");
        eq("杜比关不带场景", AudioText.of(p, "c2.dolby.ac4.decoder", s, "手机扬声器", null, "0", false, "播放器", "音乐").lines.get(6), "处理：杜比关");
        // 3. 播放器自己解 FLAC，没有系统解码器
        s = new AudioText.Source();
        s.kind = "FLAC"; s.channels = 2; s.rate = 96000; s.bits = 24; s.bitrate = 2900000; s.average = true;
        p = one(thread("AudioOut_25", 0, "MIXER", "48000", "0x6", "0x00000003", "0x4000", true, track(20632, 10390, "00000005", "00000003", 96000, 1, "-26")));
        t = AudioText.of(p, null, s, "USB 设备", null, "0", false, null);
        eq("FLAC 标题", t.title, "FLAC · 2 声道 · 24bit/96kHz");
        eq("FLAC 解码器", t.lines.get(1), "解码器：FLAC（应用自己解码）");
        eq("FLAC 码率", t.lines.get(3), "码率：约 2900 kbps");
        eq("FLAC 位深", t.lines.get(4), "位深：24bit → 32位浮点 → 输出 24bit");
        eq("被转换", t.lines.get(5), "采样率：96kHz → 输出 48kHz（被转换）");
        eq("杜比关", t.lines.get(6), "处理：杜比关");
        // 4. 文件格式和在用的解码器对不上，就不采用
        t = AudioText.of(p, "c2.android.aac.decoder", s, "手机扬声器", null, "0", true, null);
        eq("对不上不采用", t.lines.get(3), "码率：读不到（多为在线播放）");
        // 5. 5.1 混成双声道，直通
        p = one(thread("AudioOut_2D", 0, "MIXER", "48000", "0x1", "0x00000003", "0x2", false, track(5, 6, "00000001", "0000003F", 48000, 1, "0")));
        t = AudioText.of(p, "c2.dolby.eac3.decoder.eac3", null, "手机扬声器", null, "0", true, null);
        eq("5.1 混成 2", t.lines.get(2), "声道：6（5.1） → 混成 2");
        eq("没作用", t.lines.get(6), "处理：杜比未作用");
        p = one(thread("AudioOut_3D", 1, "DIRECT", "48000", "0x9000000", "0x00000003", "0x400", false, track(5, 6, "09000000", "0000003F", 48000, 1, "0")));
        t = AudioText.of(p, null, null, "HDMI", null, "0", true, null);
        eq("直通 AC3", t.lines.get(1), "解码器：AC3（直通，不在手机上解码）");
        // 6. 通知声不算；停止后没有
        eq("提示音不算", one(thread("AudioOut_D", 0, "MIXER", "48000", "0x6", "0x3", "0x2", false, track(5, 6, "00000001", "00000003", 48000, 5, "0"))), null);
        eq("没在放", one(thread("AudioOut_D", 0, "MIXER", "48000", "0x6", "0x3", "0x2", false)), null);
        // 7. 同时两路：选没静音的、媒体用途的
        p = one(thread("AudioOut_D", 0, "MIXER", "48000", "0x6", "0x3", "0x2", false, track(7, 8, "00000001", "00000003", 48000, 1, "-inf"), track(5, 6, "00000001", "00000003", 44100, 1, "-3")));
        eq("选没静音的", p.pid, 5);
        // 8. 在用的解码器
        String rm = "  Processes:\n    Pid: 100\n      Client:\n        Name: c2.dolby.ac4.decoder\n    Pid: 200\n      Client:\n        Name: c2.android.aac.decoder\n        Name: c2.android.avc.decoder\n";
        eq("解码器 100", AudioDump.codecs(rm, 100), Arrays.asList("c2.dolby.ac4.decoder"));
        eq("解码器 200 不含视频", AudioDump.codecs(rm, 200), Arrays.asList("c2.android.aac.decoder"));
        // 9. 拆文件的记录（真机的写法）
        String ex = "mediaserver 3588\nRecent extractors, most recent first:\n"
            + "  12-03 12:37:10: OggExtractor for mime NULL, pid 3588: deleted\n    track {srte: (int32_t) 48000, mime: (char*) audio/vorbis, #chn: (int32_t) 2, brte: (int32_t) 224000} : deleted\n"
            + "  12-03 12:36:00: FLACExtractor for mime NULL, pid 3588: active\n    track {srte: (int32_t) 96000, mime: (char*) audio/flac, bits: (int32_t) 24, #chn: (int32_t) 2} : active\n";
        s = AudioDump.extractor(ex, 999);
        eq("拆文件", s.kind + s.rate + s.bits, "FLAC9600024");
        eq("拆文件没有别人的", AudioDump.extractor(ex.replace("3588: active", "77: active"), 999), null);
        // 10. 挑文件
        List<AudioFiles.Entry> n1 = AudioFiles.parse("100 20 5 1000 10\n100 21 6 2000 0\n"), n2 = AudioFiles.parse("100 20 5 1000 400\n100 21 6 2000 0\n");
        eq("两个都没动：不猜", AudioFiles.pick(n1, n1, null, 100), null);
        eq("在读的那个", AudioFiles.pick(n2, n1, null, 100).inode, 5L);
        eq("切歌后只有一个", AudioFiles.pick(AudioFiles.parse("100 21 6 2000 5\n"), n2, n2.get(0), 100).inode, 6L);
        eq("空", AudioFiles.pick(new ArrayList<>(), n1, null, 100), null);
        // 10b. Salt 用系统播放器放 AC4 后暂停，去 B 站（自带 ijk 播放器）看视频：系统播放服务还开着 Salt 那首（真机 2026-12-07）
        String players = "25329\n";                                    // 辅助程序 player 的回答：只有 Salt
        eq("系统播放器：Salt 在用", AudioDump.usesPlayer(players, 25329), true);
        eq("系统播放器：B 站没用", AudioDump.usesPlayer(players, 6326), false);
        eq("系统播放器：旧的辅助程序不认这条命令", AudioDump.usesPlayer("", 25329), false);
        java.util.List<String> amz = java.util.Arrays.asList("c2.android.flac.decoder", "c2.dolby.ac4.decoder");
        eq("AC4 只是备着：去掉", AudioDump.dropIdleAc4(amz, "ac4 0 1\n"), java.util.Arrays.asList("c2.android.flac.decoder"));
        eq("AC4 只是备着（四项回答）：去掉", AudioDump.dropIdleAc4(amz, "ac4 0 1 0\n"), java.util.Arrays.asList("c2.android.flac.decoder"));
        eq("AC4 在解码：留着", AudioDump.dropIdleAc4(amz, "ac4 1 1\n"), amz);
        eq("没有日志：拿不准就留着", AudioDump.dropIdleAc4(amz, "ac4 0 0\n"), amz);
        eq("旧的辅助程序不认这条命令：留着", AudioDump.dropIdleAc4(amz, ""), amz);
        eq("系统播放器：不是数字的行不算", AudioDump.usesPlayer("pid 6326\n", 6326), false);
        List<AudioFiles.Entry> svc = AudioFiles.parse("3564 81 7 8839527 5000\n");   // mediaserver 开着 Salt 那首
        eq("B 站：不拿系统播放服务开的文件", AudioFiles.pick(svc, svc, null, 6326, false), null);
        eq("Salt：自己没开文件，用系统播放服务开的", AudioFiles.pick(svc, svc, null, 25329, true).inode, 7L);
        String exAc4 = "mediaserver 3564\nRecent extractors, most recent first:\n  12-07 01:07:31: MPEG4Extractor for mime NULL, pid 3564: active\n    track {trID: (int32_t) 1, srte: (int32_t) 48000, mime: (char*) audio/ac4, #chn: (int32_t) 2} : active\n";
        eq("B 站：不拿系统播放服务拆的格式", AudioDump.extractor(exAc4, 6326, false), null);
        eq("Salt：用系统播放服务拆的格式", AudioDump.extractor(exAc4, 25329, true).kind, "AC4");
        eq("格式不对的行忽略", AudioFiles.parse("x y z\n1 2 3 4\n").size(), 0);
        // 11. 蓝牙
        eq("蓝牙", AudioDump.bluetooth("mCodecConfig: {codecName:LDAC,mCodecType:4,mCodecPriority:1000000,mSampleRate:0x8(96000),mBitsPerSample:0x2(24),mChannelMode:0x2(STEREO)}"), "LDAC 24bit/96kHz");
        eq("蓝牙没连", AudioDump.bluetooth("nothing here"), null);
        // 11a. AC4 IMS / 调音实时配置解析
        eq("ac4cfg 正常：IMS=0 TUNE=2 MC=1", java.util.Arrays.toString(AudioDump.parseAc4Cfg("ac4cfg 0 2 1\n")), "[0, 2, 1]");
        eq("ac4cfg 正常：IMS=1 TUNE=3 MC=0", java.util.Arrays.toString(AudioDump.parseAc4Cfg("ac4cfg 1 3 0")), "[1, 3, 0]");
        eq("hrircfg 正常：设置 2、生效 0", java.util.Arrays.toString(AudioDump.parseHrirCfg("hrircfg 2 0\n")), "[2, 0]");
        eq("hrircfg 正常：FABIAN（3）", java.util.Arrays.toString(AudioDump.parseHrirCfg("hrircfg 3 3")), "[3, 3]");
        eq("hrircfg 越界/非法/后台不知道：返回 null", AudioDump.parseHrirCfg("hrircfg 4 0") == null && AudioDump.parseHrirCfg("hrircfg ? ?") == null && AudioDump.parseHrirCfg("ac4cfg 0 2 1") == null && AudioDump.parseHrirCfg(null) == null, true);
        eq("ac4cfg 越界/非法：返回 null", AudioDump.parseAc4Cfg("ac4cfg 2 2 1") == null && AudioDump.parseAc4Cfg("ac4cfg 0 4 1") == null && AudioDump.parseAc4Cfg("") == null, true);
        // 11b. 展开的通知最多 10 行（真机截图量出每行约 18 个汉字宽）：各种长的情况都不能超
        String[] devs = {"OPPO Enco X3", "手机扬声器", "Sony WH-1000XM5 Headphones"};
        String[] bts = {"LHDC V5 24bit/192kHz", "AptX Adaptive 24bit/96kHz", null};
        int worst = 0;
        Map<String, Integer> longs = new TreeMap<>();
        for (int tt : new int[]{0, 1, 4, 5, 7, 8}) for (String mask : new String[]{"00000003", "0000003F", "0002D63F"}) for (String fmt : new String[]{"00000001", "00000005", "09000000"})
            for (String dv : devs) for (String bb : bts) for (String sp : new String[]{"0", "1", "2"}) for (String cd : new String[]{null, "c2.dolby.eac3.decoder.eac3", "c2.android.flac.decoder"}) for (int k = 0; k < 4; k++) {
                AudioText.Source q = null;
                if (k > 0) { q = new AudioText.Source(); q.kind = k == 1 ? "FLAC" : k == 2 ? "E-AC3 JOC" : "DSD"; q.channels = 6; q.rate = k == 3 ? 2822400 : 44100; q.bits = 24; q.bitrate = 9216000; q.average = true; }
                p = one(thread("AudioOut_D", tt, "X", "192000", "0x6", "0x3", "0x80", false, track(5, 6, fmt, mask, 48000, 1, "-1.5")));
                t = AudioText.of(p, cd, q, dv, bb, sp, true, "Salt Player");
                int n = 0;
                for (String l : t.lines) { int m = (int) Math.ceil(width(l) / 18.0); n += m; if (m > 1) longs.merge(l.replaceAll("（.*", "").replaceAll("[0-9]+", "#"), 1, Integer::sum); }
                if (n > worst) worst = n;
                if (n > 10) { eq("超过 10 行：" + t.lines, n, 10); }
            }
        eq("最长的情况不超过 10 行", worst <= 10, true);
        eq("截图里那行刚好一行", width("处理：杜比音效没作用到这路声音，空间") <= 18.0 && width("采样率：48kHz → 输出 192kHz（被转换）") <= 18.0, true);
        eq("截图里那行要两行", width("设备：OPPO Enco X3（LHDC V5 24bit/192kHz）") > 18.0, true);
        System.out.println("最多 " + worst + " 行，会折成两行的：" + longs.keySet());
        // 12. 录下的真机数据
        for (String f : a) {
            String d = read(f);
            List<AudioDump.Playing> l = AudioDump.parse(d);
            int yes = 0;
            for (String line : d.split("\n")) if (line.matches("^\\s+(?:\\S{1,2}\\s+)?\\d+\\s+yes\\s+\\d+/.*")) yes++;
            AudioDump.Playing m = AudioDump.main(l);
            System.out.println(f.replaceAll(".*[/\\\\]", "") + "：活动 " + l.size() + " 路（文件里标 yes 的共 " + yes + " 行），主 = " + (m == null ? "没有" : "线程类型 " + m.threadType + " 格式 " + m.format + " 声道 " + AudioNames.channels(m.mask) + " 采样率 " + m.rate + " 设备 0x" + Long.toHexString(m.devices) + " DAP " + m.dap));
        }
        System.out.println("通过 " + ok + "，失败 " + bad);
        System.exit(bad);
    }
}
