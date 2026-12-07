package org.lunaris.dolby.info;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 系统资源管理列着的 AC4 解码器是不是真在解码（Amazon 切到普通歌曲时会建一个 AC4 解码器备着、一帧不解），
 * 以及第一帧有没有对象。问后台小程序的 ac4 命令；它最多要看 1.2 秒，而且小程序一次只答一个，所以结果缓存一阵：
 * 解码器名单原文（里面有每个解码器实例的编号）或这路声音变了就重问，否则过了 ttl 才再问。不依赖安卓类，可以在电脑上测试。
 */
public final class Ac4Probe {
    /** 问小程序（测试里换成假的）。 */
    public interface Asker {
        String ask() throws IOException;
    }

    private final long ttl;
    private String key;
    private long at;
    private String answer;

    public Ac4Probe(long ttlMs) {
        ttl = ttlMs;
    }

    /** 名单里有没有 AC4 解码器。 */
    public static boolean hasAc4(List<String> names) {
        for (String n : names) if ("AC4".equals(AudioNames.codecKind(n))) return true;
        return false;
    }

    /**
     * @param names 这个应用开着的解码器（AudioDump.codecs 的结果）
     * @param key   解码器名单原文 + 这路声音的特征；变了就重问
     * @return 去掉只是备着的 AC4 之后的名单；没有 AC4 就原样返回、不问
     */
    public synchronized List<String> filter(List<String> names, String key, long now, Asker asker) {
        if (!hasAc4(names)) {
            this.key = null;
            answer = null;
            return names;
        }
        if (answer == null || !key.equals(this.key) || now - at >= ttl) {
            try {
                answer = asker.ask();
            } catch (IOException e) {
                answer = "";
            }
            this.key = key;
            at = now;
        }
        return AudioDump.dropIdleAc4(new ArrayList<>(names), answer);
    }

    /** 上一次 filter 问到的：正在解码的 AC4 第一帧都没有对象（IMS）。 */
    public synchronized boolean noObjects() {
        return AudioDump.ac4NoObjects(answer);
    }
}
