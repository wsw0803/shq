package com.tencent.tim;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import java.util.Random;

/**
 * 极光天空背景：深色夜空 + 氛围光晕 + 闪烁星点 + 月牙 + 柔和极光光带 + 底部山影。
 * 极光用多层宽描边叠加模拟柔光，避免细线条的“铁丝网”观感；
 * 光带缓慢摆动并呼吸，铺满整屏。
 */
public class AuroraSkyView extends View {

    private static final int RIBBON_COUNT = 5;
    private static final int STAR_COUNT = 90;

    private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] starX = new float[STAR_COUNT];
    private final float[] starY = new float[STAR_COUNT];
    private final float[] starR = new float[STAR_COUNT];
    private final float[] starA = new float[STAR_COUNT];
    private final float[] starP = new float[STAR_COUNT];
    private final Path[] ribbons = new Path[RIBBON_COUNT];
    private final float[] ribbonPhase = new float[RIBBON_COUNT];
    private final float[] ribbonAmp = new float[RIBBON_COUNT];
    private final float[] ribbonSpeed = new float[RIBBON_COUNT];
    private final Path farHill = new Path();
    private final Path nearHill = new Path();
    private final Path moon = new Path();

    private Aurora.Palette palette;
    private Shader skyShader, glowA, glowB, glowC, moonGlow, ribbonShader, hillShader, vignette;
    private int w, h;
    private float density = 1f;
    private boolean playing;
    private long lastFrame, elapsed;
    private boolean built;

    public AuroraSkyView(Context context) {
        this(context, null);
    }

    public AuroraSkyView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public AuroraSkyView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setClickable(false);
        setFocusable(false);
        Random r = new Random(71);
        for (int i = 0; i < STAR_COUNT; i++) {
            starX[i] = r.nextFloat();
            starY[i] = r.nextFloat() * 0.72f;
            starR[i] = 0.45f + r.nextFloat() * 1.05f;
            starA[i] = 0.18f + r.nextFloat() * 0.62f;
            starP[i] = r.nextFloat() * 6.283f;
        }
        for (int i = 0; i < RIBBON_COUNT; i++) {
            ribbons[i] = new Path();
            ribbonPhase[i] = i * 1.37f;
            ribbonAmp[i] = 0.028f + 0.012f * (i % 3);
            ribbonSpeed[i] = 0.16f + 0.05f * i;
        }
        palette = Aurora.palette(context);
    }

    public void setPalette(Aurora.Palette p) {
        if (p == null || p == palette) return;
        palette = p;
        build();
        invalidate();
    }

    public void play(boolean enable) {
        if (playing == enable) return;
        playing = enable;
        lastFrame = 0;
        invalidate();
    }

    public boolean isPlaying() {
        return playing;
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        // 弹窗等其它窗口拿到焦点时暂停刷新，回到本页再继续
        lastFrame = 0;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        this.w = w;
        this.h = h;
        density = getResources().getDisplayMetrics().density;
        build();
    }

    private void build() {
        if (w <= 0 || h <= 0) return;
        Aurora.Palette p = palette;
        skyShader = new LinearGradient(0, 0, 0, h,
                new int[]{0xFF050816, 0xFF0A1230, 0xFF121C42, 0xFF0A1026},
                new float[]{0f, 0.32f, 0.68f, 1f}, Shader.TileMode.CLAMP);
        glowA = radial(w * 0.18f, h * 0.20f, h * 0.55f, p.start, 42);
        glowB = radial(w * 0.86f, h * 0.12f, h * 0.50f, p.end, 46);
        glowC = radial(w * 0.55f, h * 0.52f, h * 0.70f, p.middle, 30);
        moonGlow = radial(w * 0.80f, h * 0.105f, 72f * density, p.start, 36);
        ribbonShader = new LinearGradient(0, 0, w, 0,
                new int[]{withAlpha(p.start, 0), withAlpha(p.start, 235), withAlpha(p.middle, 255),
                        withAlpha(p.end, 245), withAlpha(p.middle, 200), withAlpha(p.end, 0)},
                new float[]{0f, 0.14f, 0.36f, 0.58f, 0.82f, 1f}, Shader.TileMode.CLAMP);
        hillShader = new LinearGradient(0, h * 0.78f, 0, h,
                new int[]{0x00101C3C, 0xCC0B1430, 0xFF050A16}, null, Shader.TileMode.CLAMP);
        vignette = new RadialGradient(w * 0.5f, h * 0.42f, Math.max(w, h) * 0.78f,
                new int[]{0x00000000, 0x00000000, 0x66000000},
                new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP);

        for (int i = 0; i < RIBBON_COUNT; i++) {
            Path path = ribbons[i];
            path.reset();
            float yBase = h * (0.12f + 0.085f * i);
            float amp = h * ribbonAmp[i];
            float phase = ribbonPhase[i];
            float freq = 1.15f + 0.22f * i;
            int samples = 40;
            for (int s = 0; s <= samples; s++) {
                float xf = s / (float) samples;
                float x = -0.15f * w + xf * 1.3f * w;
                float y = yBase
                        + amp * (float) Math.sin(xf * Math.PI * 2 * freq + phase)
                        + amp * 0.45f * (float) Math.sin(xf * Math.PI * 2 * freq * 2.1f + phase * 1.7f);
                if (s == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
        }

        farHill.reset();
        nearHill.reset();
        int hs = 36;
        for (int i = 0; i <= hs; i++) {
            float xf = i / (float) hs;
            float x = xf * w;
            float y1 = h * (0.845f + 0.022f * (float) Math.sin(xf * 7.3f + 0.8f)
                    + 0.012f * (float) Math.sin(xf * 17f + 2.1f));
            if (i == 0) {
                farHill.moveTo(0, h);
                farHill.lineTo(x, y1);
            } else farHill.lineTo(x, y1);
            float y2 = h * (0.90f + 0.020f * (float) Math.sin(xf * 5.2f + 2.4f)
                    + 0.010f * (float) Math.sin(xf * 13f + 0.4f));
            if (i == 0) {
                nearHill.moveTo(0, h);
                nearHill.lineTo(x, y2);
            } else nearHill.lineTo(x, y2);
        }
        farHill.lineTo(w, h);
        farHill.close();
        nearHill.lineTo(w, h);
        nearHill.close();

        float mx = w * 0.80f, my = h * 0.105f, mr = 13f * density;
        Path c1 = new Path();
        c1.addCircle(mx, my, mr, Path.Direction.CW);
        Path c2 = new Path();
        c2.addCircle(mx + mr * 0.42f, my - mr * 0.18f, mr * 0.92f, Path.Direction.CW);
        moon.reset();
        try {
            moon.op(c1, c2, Path.Op.DIFFERENCE);
        } catch (Throwable t) {
            moon.set(c1);
        }
        built = true;
    }

    private Shader radial(float cx, float cy, float radius, int color, int alpha) {
        return new RadialGradient(cx, cy, radius, withAlpha(color, alpha), withAlpha(color, 0),
                Shader.TileMode.CLAMP);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (!built || w <= 0 || h <= 0) return;
        if (playing && isShown() && getWindowVisibility() == VISIBLE && hasWindowFocus()) {
            long now = SystemClock.uptimeMillis();
            if (lastFrame != 0) elapsed += Math.min(80, now - lastFrame);
            lastFrame = now;
            postInvalidateDelayed(33);
        }
        float t = elapsed / 1000f;

        // 夜空底色
        brush.setStyle(Paint.Style.FILL);
        brush.setShader(skyShader);
        brush.setAlpha(255);
        c.drawRect(0, 0, w, h, brush);
        // 三团氛围光晕
        brush.setShader(glowA);
        c.drawRect(0, 0, w, h, brush);
        brush.setShader(glowB);
        c.drawRect(0, 0, w, h, brush);
        brush.setShader(glowC);
        c.drawRect(0, 0, w, h, brush);
        brush.setShader(null);

        // 星点闪烁
        for (int i = 0; i < STAR_COUNT; i++) {
            float tw = 0.72f + 0.28f * (float) Math.sin(t * 1.3f + starP[i]);
            int a = (int) (starA[i] * tw * 255f);
            brush.setColor(withAlpha(0xFFFFFFFF, Math.max(0, Math.min(255, a))));
            c.drawCircle(starX[i] * w, starY[i] * h, starR[i] * density, brush);
        }

        // 月牙 + 月晕
        brush.setShader(moonGlow);
        c.drawRect(0, 0, w, h, brush);
        brush.setShader(null);
        brush.setColor(0xFFE9F5FF);
        brush.setAlpha(225);
        c.drawPath(moon, brush);

        // 极光光带：多层宽描边叠加成柔光，缓慢摆动并呼吸
        float band = h * 0.105f;
        float[] widths = {1.0f, 0.74f, 0.50f, 0.30f, 0.14f};
        int[] alphas = {9, 14, 22, 34, 52};
        brush.setStyle(Paint.Style.STROKE);
        brush.setStrokeCap(Paint.Cap.ROUND);
        brush.setStrokeJoin(Paint.Join.ROUND);
        brush.setShader(ribbonShader);
        for (int i = 0; i < RIBBON_COUNT; i++) {
            float phase = ribbonPhase[i];
            float dx = (float) Math.sin(t * ribbonSpeed[i] + phase) * w * 0.055f;
            float dy = (float) Math.sin(t * ribbonSpeed[i] * 0.7f + phase * 1.6f) * h * 0.008f;
            float breathe = 0.82f + 0.18f * (float) Math.sin(t * 0.45f + phase);
            c.save();
            c.translate(dx, dy);
            for (int k = 0; k < widths.length; k++) {
                brush.setStrokeWidth(band * widths[k]);
                brush.setAlpha(Math.max(0, Math.min(255, (int) (alphas[k] * breathe))));
                c.drawPath(ribbons[i], brush);
            }
            c.restore();
        }
        brush.setShader(null);
        brush.setStyle(Paint.Style.FILL);

        // 底部山影
        brush.setShader(hillShader);
        brush.setAlpha(200);
        c.drawPath(farHill, brush);
        brush.setAlpha(235);
        c.drawPath(nearHill, brush);
        brush.setShader(null);

        // 四周轻微压暗，突出中间内容
        brush.setShader(vignette);
        brush.setAlpha(255);
        c.drawRect(0, 0, w, h, brush);
        brush.setShader(null);
    }
}
