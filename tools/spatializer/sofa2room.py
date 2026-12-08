"""把 SOFA 格式的 HRIR 换进 OPLUS 空间音频房间模型（/odm/etc/spatializer/SPAT_AUDIOX_ROOMMODEL_*.bin）。

房间模型文件（429420 字节，int16，无校验，只核对各段长度之和）：
  0x000000  早期反射 BRIR  头 (16, 2, 1024, 1)          —— 不动
  0x010008  直达声 HRIR 左  头 (250, 1, 256, 1)          —— 换
  0x02f410  直达声 HRIR 右  头 (250, 1, 256, 1)          —— 换
  0x04e818  左右附加延迟（各 250 个，全 0）               —— 不动
  0x04ec00  球面快速查表 12602 × (三角形, 权重×3)         —— 不动，用来求 250 个节点的方向
  0x0675d0  三角剖分 496 × 3，之后是早期反射的查表        —— 不动

节点方向由查表反推：格点从仰角 -85° 起每 5° 一行、每行方位 0..359，最后两个是头顶和脚下；
某节点在某格点权重满值（32767）就是它的位置。得到的是规整经纬网（0° 圈 72 个、±15° 各 36 …… ±90° 各 1），
方位以左为正（90° 时左耳先到），仰角以上为正。这些约定和 SOFA 的球坐标一致，已用原厂 HRIR 的双耳时间差和频谱核对。

转换：每个节点取 SOFA 里同方向的测量（不插值，找不到就报错），整体平移让直达声起点对齐原厂（双耳时间差不变），
再按 200 Hz–1 kHz 的平均能量对齐原厂电平，四舍五入成 int16。要求 SOFA 是 48 kHz，最好已做扩散场均衡。

需要 numpy、h5py。用法：
  python sofa2room.py 原厂房间模型.bin 输入.sofa 输出.bin
"""
import struct
import sys

import h5py
import numpy as np

SIZE = 429420
HRIR_L, HRIR_R = 0x10008 + 8, 0x2f410 + 8
FT, SG = 0x4ec00, 0x675d0
N, TAPS = 250, 256


def node_dirs(d):
    """250 个节点的 (方位, 仰角)，度。"""
    ft = [struct.unpack_from('<4h', d, FT + 8 * i) for i in range(12602)]
    ntri = struct.unpack_from('<h', d, SG)[0]
    tri = [struct.unpack_from('<3h', d, SG + 2 + 6 * i) for i in range(ntri)]
    pts = [(az, el) for el in range(-85, 90, 5) for az in range(360)] + [(0, 90), (0, -90)]
    hits = {}
    for k, (t, *w) in enumerate(ft):
        for node, wi in zip(tri[t], w):
            if wi >= 32760:
                hits.setdefault(node, []).append(pts[k])
    dirs = {}
    for n, h in hits.items():
        pole = [p for p in h if abs(p[1]) == 90]
        dirs[n] = pole[0] if pole else min(h, key=lambda p: (p[1] % 15 != 0, p[0] % 5 != 0))
    if sorted(dirs) != list(range(N)):
        sys.exit('节点方向没有全部解出来，文件格式和预期不同')
    return [dirs[n] for n in range(N)]


def onset(x):
    return int(np.argmax(np.abs(x) > 0.1 * np.abs(x).max()))


def band_energy(x, fs=48000):
    H = np.abs(np.fft.rfft(x, 4096, axis=-1)) ** 2
    fr = np.fft.rfftfreq(4096, 1 / fs)
    return H[..., (fr >= 200) & (fr <= 1000)].mean()


def main():
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    tmpl, sofa, out = sys.argv[1:]
    d = bytearray(open(tmpl, 'rb').read())
    if len(d) != SIZE or struct.unpack_from('<4h', d, 0x10008) != (250, 1, 256, 1):
        sys.exit('原厂房间模型大小或格式不对')
    dirs = node_dirs(d)
    a = np.frombuffer(bytes(d), dtype='<i2')
    oL = a[HRIR_L // 2:][:N * TAPS].reshape(N, TAPS).astype(float)
    oR = a[HRIR_R // 2:][:N * TAPS].reshape(N, TAPS).astype(float)

    f = h5py.File(sofa, 'r')
    fs = float(np.ravel(f['Data.SamplingRate'][:])[0])
    if fs != 48000:
        sys.exit(f'SOFA 采样率是 {fs}，要 48000')
    ir, pos = f['Data.IR'][:], f['SourcePosition'][:]
    new = np.zeros((N, 2, TAPS))
    for n, (az, el) in enumerate(dirs):
        m = np.where((np.abs(((pos[:, 0] - az + 180) % 360) - 180) < 0.01) & (np.abs(pos[:, 1] - el) < 0.01))[0]
        if not len(m):
            sys.exit(f'SOFA 里没有方向 方位 {az} 仰角 {el}')
        x = ir[m[0], :, :]
        if x.shape[-1] < TAPS:
            x = np.pad(x, ((0, 0), (0, TAPS - x.shape[-1])))
        new[n] = x[:, :TAPS]

    # 时间对齐：先到的那只耳朵的起点对到原厂的中位数
    o_on = int(np.median([min(onset(oL[n]), onset(oR[n])) for n in range(N)]))
    s_on = int(np.median([min(onset(new[n, 0]), onset(new[n, 1])) for n in range(N)]))
    shift = s_on - o_on
    if shift > 0:
        lost = np.abs(new[:, :, :shift]).max() / np.abs(new).max()
        if lost > 0.03:   # SADIE 开头有约 1% 的预振铃，切掉听不出；再大就不对了
            sys.exit(f'对齐要丢掉开头 {shift} 点，里面有 {lost:.1%} 的峰值，不安全')
        new = np.concatenate([new[:, :, shift:], np.zeros((N, 2, shift))], axis=2)
        new[:, :, :4] *= np.sin(np.linspace(0, np.pi / 2, 4, endpoint=False) + np.pi / 8) ** 2   # 切口淡入
    elif shift < 0:
        new = np.concatenate([np.zeros((N, 2, -shift)), new[:, :, :shift]], axis=2)

    # 电平：200 Hz–1 kHz 平均能量对齐原厂
    g = np.sqrt(band_energy(np.concatenate([oL, oR])) / band_energy(new.reshape(-1, TAPS)))
    new *= g
    peak = np.abs(new).max()
    if peak > 32767:
        sys.exit(f'对齐电平后峰值 {peak:.0f} 超出 int16')
    q = np.round(new).astype('<i2')
    d[HRIR_L:HRIR_L + N * TAPS * 2] = q[:, 0, :].tobytes()
    d[HRIR_R:HRIR_R + N * TAPS * 2] = q[:, 1, :].tobytes()
    assert len(d) == SIZE
    open(out, 'wb').write(d)
    print(f'写出 {out}：平移 {shift} 点，增益 {20 * np.log10(g):+.1f} dB，峰值 {peak:.0f}')


if __name__ == '__main__':
    main()
