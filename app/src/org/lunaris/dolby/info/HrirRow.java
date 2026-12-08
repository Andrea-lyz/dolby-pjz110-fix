package org.lunaris.dolby.info;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.compose.foundation.DarkThemeKt;
import androidx.compose.foundation.layout.SizeKt;
import androidx.compose.material.icons.Icons;
import androidx.compose.material.icons.filled.SpatialTrackingKt;
import androidx.compose.material3.ColorScheme;
import androidx.compose.material3.MaterialTheme;
import androidx.compose.runtime.Composer;
import androidx.compose.runtime.MutableState;
import androidx.compose.runtime.SnapshotStateKt;
import androidx.compose.runtime.internal.ComposableLambdaKt;
import androidx.compose.ui.Modifier;
import androidx.compose.ui.viewinterop.AndroidView_androidKt;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import kotlin.Unit;
import kotlin.jvm.functions.Function3;
import org.lunaris.dolby.ui.components.ModernComponentsKt;

/**
 * 杜比 App「高级」页里的“空间音频头部模型”卡片：原厂 / SADIE II D1（KU100）/ SADIE II D2（KEMAR，默认）。
 * 换的是手机自带耳机空间音频的直达声 HRIR；由后台小程序调模块的 hrir.sh（NoMount 路径规则）并写入 config.conf。
 * 空间音频只在耳机连上时读一次，所以换完要断开再连上耳机。
 */
public final class HrirRow {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "hrir-cfg");
        t.setDaemon(true);
        return t;
    });

    // 0 正常；1 后台没响应；2 刚才没切成功
    private static MutableState<Integer> wantState;
    private static MutableState<Integer> nowState;
    private static MutableState<Integer> errState;
    private static MutableState<Boolean> changedState;   // 本次在 App 里切过，提示重连耳机
    private static boolean initialized = false;

    private HrirRow() {}

    public static void refresh() {
        WORKER.execute(() -> {
            int[] cfg = null;
            try {
                cfg = AudioDump.parseHrirCfg(InfoClient.ask("hrircfg").text);
            } catch (Exception ignored) {
            }
            final int[] res = cfg;
            MAIN.post(() -> {
                if (errState == null) return;
                if (res == null) {
                    errState.setValue(1);
                    return;
                }
                if (errState.getValue() == 1) errState.setValue(0);
                wantState.setValue(res[0]);
                nowState.setValue(res[1]);
            });
        });
    }

    private static void select(int mode) {
        if (mode < 0 || mode > 2 || wantState == null) return;
        Integer cur = wantState.getValue();
        if (cur != null && cur == mode && nowState.getValue() != null && nowState.getValue() == mode) return;
        wantState.setValue(mode);
        WORKER.execute(() -> {
            boolean ok = false;
            boolean reached = false;
            try {
                String t = InfoClient.ask("set_hrir " + mode).text;
                reached = t != null && !t.isEmpty();
                ok = t != null && t.trim().equals("ok");
            } catch (Exception ignored) {
            }
            final boolean fOk = ok, fReached = reached;
            MAIN.post(() -> {
                if (errState == null) return;
                errState.setValue(fOk ? 0 : fReached ? 2 : 1);
                if (fOk) changedState.setValue(true);
                refresh();
            });
        });
    }

    static String desc(int want, int now, int err, boolean changed, boolean zh) {
        String s;
        switch (want) {
            case 1:
                s = zh ? "SADIE II D1：KU100 人工头实测，前后、侧方线索清楚" : "SADIE II D1: measured on a KU100 dummy head";
                break;
            case 2:
                s = zh ? "SADIE II D2（推荐）：KEMAR 人工头实测，转头时声像变化最平滑" : "SADIE II D2 (default): KEMAR dummy head, smoothest when turning";
                break;
            default:
                s = zh ? "原厂：手机自带的头部模型" : "Stock: the phone's own head model";
                break;
        }
        if (err == 1) return s + (zh ? "\n后台服务没有响应，请确认模块已生效、AUDIO_INFO=1" : "\nHelper not responding; check the module is active and AUDIO_INFO=1");
        if (err == 2) return s + (zh ? "\n没切成功（详见模块“操作”里的状态），仍是之前的设置" : "\nSwitch failed; see the module action for details");
        if (now != want) return s + (zh ? "\n设置还没生效，重启手机或再选一次" : "\nNot applied yet; reboot or select again");
        if (changed) return s + (zh ? "\n已切换：断开再连上耳机后生效" : "\nSwitched: reconnect your headphones to apply");
        return s + (zh ? "\n只换直达声部分，房间感不变；换完需断开再连上耳机" : "\nOnly the direct sound changes; reconnect headphones after switching");
    }

    private static final class PickerView extends LinearLayout {
        private final float dp;
        private final TextView descView;
        private final LinearLayout track;
        private final TextView[] btns = new TextView[3];

        PickerView(Context context) {
            super(context);
            this.dp = getResources().getDisplayMetrics().density;
            setOrientation(VERTICAL);
            setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            setPadding(dp(2), dp(4), dp(2), dp(4));

            descView = new TextView(context);
            descView.setTextSize(12.5f);
            descView.setPadding(0, 0, 0, dp(10));
            addView(descView);

            track = new LinearLayout(context);
            track.setOrientation(HORIZONTAL);
            track.setPadding(dp(4), dp(4), dp(4), dp(4));
            track.setLayoutParams(new LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            addView(track);

            for (int i = 0; i < 3; i++) {
                final int mode = i;
                TextView b = new TextView(context);
                LayoutParams lp = new LayoutParams(0, dp(38), 1f);
                if (i > 0) lp.setMarginStart(dp(4));
                b.setLayoutParams(lp);
                b.setGravity(Gravity.CENTER);
                b.setTextSize(12.5f);
                b.setSingleLine(true);
                b.setOnClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                    select(mode);
                });
                btns[i] = b;
                track.addView(b);
            }
        }

        private int dp(float v) {
            return Math.round(v * dp);
        }

        void update(int want, int now, int err, boolean changed, boolean zh,
                    int cTrack, int cPri, int cOnPri, int cOnSurfVar) {
            descView.setText(desc(want, now, err, changed, zh));
            descView.setTextColor(cOnSurfVar);

            GradientDrawable trackBg = new GradientDrawable();
            trackBg.setColor(cTrack);
            trackBg.setCornerRadius(dp(16));
            track.setBackground(trackBg);

            String[] labels = zh
                    ? new String[]{"原厂", "D1 KU100", "D2 KEMAR"}
                    : new String[]{"Stock", "D1 KU100", "D2 KEMAR"};
            for (int i = 0; i < 3; i++) {
                boolean active = (i == want);
                TextView b = btns[i];
                b.setText(labels[i]);
                b.setTextColor(active ? cOnPri : cOnSurfVar);
                b.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                if (active) {
                    GradientDrawable pill = new GradientDrawable();
                    pill.setColor(cPri);
                    pill.setCornerRadius(dp(12));
                    b.setBackground(pill);
                } else {
                    b.setBackground(null);
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static final Function3<Object, Composer, Integer, Unit> CONTENT = (Function3<Object, Composer, Integer, Unit>) (Object)
            ComposableLambdaKt.composableLambdaInstance(0x2d51a709, true, (Function3<Object, Composer, Integer, Unit>) (column, composer, changed) -> {
        if (wantState == null) wantState = SnapshotStateKt.mutableStateOf$default(2, null, 2, null);
        if (nowState == null) nowState = SnapshotStateKt.mutableStateOf$default(2, null, 2, null);
        if (errState == null) errState = SnapshotStateKt.mutableStateOf$default(0, null, 2, null);
        if (changedState == null) changedState = SnapshotStateKt.mutableStateOf$default(false, null, 2, null);
        if (!initialized) {
            initialized = true;
            refresh();
        }
        boolean zh = AudioInfo.zh();
        int want = wantState.getValue() != null ? wantState.getValue() : 2;
        int now = nowState.getValue() != null ? nowState.getValue() : want;
        int err = errState.getValue() != null ? errState.getValue() : 0;
        boolean chg = Boolean.TRUE.equals(changedState.getValue());

        boolean dark = DarkThemeKt.isSystemInDarkTheme(composer, 0);
        ColorScheme cs = MaterialTheme.INSTANCE.getColorScheme(composer, 6);
        final int cTrack = Ac4SettingsRow.readColor(cs, "getSurfaceContainerHighest-0d7_KjU", dark ? 0xFF33353D : 0xFFE3E5EC);
        final int cPri = Ac4SettingsRow.readColor(cs, "getPrimary-0d7_KjU", dark ? 0xFFAAC7FF : 0xFF3B5BA9);
        final int cOnPri = Ac4SettingsRow.readColor(cs, "getOnPrimary-0d7_KjU", dark ? 0xFF0A305F : 0xFFFFFFFF);
        final int cOnSurfVar = Ac4SettingsRow.readColor(cs, "getOnSurfaceVariant-0d7_KjU", dark ? 0xFFC4C6D0 : 0xFF44474F);

        Modifier fillW = SizeKt.fillMaxWidth$default(Modifier.Companion, 0f, 1, null);
        AndroidView_androidKt.AndroidView(
                c -> {
                    PickerView v = new PickerView(c);
                    v.update(want, now, err, chg, zh, cTrack, cPri, cOnPri, cOnSurfVar);
                    return v;
                },
                fillW,
                v -> {
                    v.update(want, now, err, chg, zh, cTrack, cPri, cOnPri, cOnSurfVar);
                    return Unit.INSTANCE;
                },
                composer, 48, 0);
        return Unit.INSTANCE;
    });

    @SuppressWarnings("unchecked")
    public static final Function3<Object, Composer, Integer, Unit> ITEM = (Function3<Object, Composer, Integer, Unit>) (Object)
            ComposableLambdaKt.composableLambdaInstance(0x2d51a708, true, (Function3<Object, Composer, Integer, Unit>) (item, composer, changed) -> {
        ModernComponentsKt.ModernSettingsCard(
                AudioInfo.zh() ? "空间音频头部模型" : "Spatial audio head model",
                SpatialTrackingKt.getSpatialTracking(Icons.INSTANCE.getDefault()),
                null, CONTENT, composer, 3072, 4);
        return Unit.INSTANCE;
    });
}
