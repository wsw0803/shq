package com.tencent.tim;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import java.util.Random;

/**
 * 极光动态背景（全屏铺满，所有坐标按屏幕宽高比例计算，DPI 缩放后仍铺满）。
 * 支持深色 / 浅色两套配色，并按当前氛围色调整底色、光斑、薄纱与幕帘。
 *
 * 参考人气很高的 CSS「Auroral」思路（超大渐变层缓慢旋转/平移 + 星空），
 * 再叠加流行的 mesh gradient 光斑与极光幕帘：
 *  - 3 层超大斜向渐变薄纱缓慢旋转平移，铺满整屏
 *  - 5 团大半径氛围光斑在整屏范围缓慢漂移
 *  - 5 条极光幕帘（竖向渐变、左右摆动），Android 12+ 带模糊
 *  - 110 颗闪烁星点 + 月牙 + 偶尔划过的流星
 *  - 底部柔和山影 + 四周暗角
 */
public class AuroraSkyView extends View {

    private static final int STAR_COUNT = 110;
    private static final int BLOB_COUNT = 5;
    private static final int CURTAIN_COUNT = 5;
    private static final int SHEET_COUNT = 3;

    private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] starX = new float[STAR_COUNT];
    private final float[] starY = new float[STAR_COUNT];
    private final float[] starR = new float[STAR_COUNT];
    private final float[] starA = new float[STAR_COUNT];
    private final float[] starP = new float[STAR_COUNT];
    private final Path[] curtains = new Path[CURTAIN_COUNT];
    private final float[] curtainXs = new float[24];
    private final Path farHill = new Path();
    private final Path nearHill = new Path();
    private final Path moon = new Path();

    private Aurora.Palette palette;
    private Shader skyShader, blobStart, blobMid, blobEnd, moonGlow, curtainShader, hillShader, vignette;
    private final Shader[] sheetShaders = new Shader[SHEET_COUNT];
    /** 幕帘先画到 1/6 分辨率的离屏位图，再做盒式模糊后放大，得到柔和光带（不依赖高版本 API）。 */
    private Bitmap glowBmp;
    private Canvas glowCanvas;
    private int glowW, glowH;
    private int[] glowPixels;
    private int[] glowTmp;
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private float blobRadius;
    private int w, h;
    private float density = 1f;
    private boolean playing, built, light;
    private long lastFrame, elapsed;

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
            starY[i] = r.nextFloat() * 0.82f;
            starR[i] = 0.4f + r.nextFloat() * 1.0f;
            starA[i] = 0.15f + r.nextFloat() * 0.65f;
            starP[i] = r.nextFloat() * 6.283f;
        }
        for (int i = 0; i < CURTAIN_COUNT; i++) curtains[i] = new Path();
        palette = Aurora.palette(context);
    }

    public void setPalette(Aurora.Palette p) {
        if (p == null || p == palette) return;
        palette = p;
        build();
        invalidate();
    }

    /** 浅色模式：浅底 + 淡色极光，不画星星、月牙和流星。 */
    public void setLight(boolean isLight) {
        if (light == isLight) return;
        light = isLight;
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
        float maxDim = Math.max(w, h);
        int c0, c1, c2, c3;
        if (light) {
            c0 = blend(0xFFF7FAFF, p.start, 0.10f);
            c1 = blend(0xFFEEF4FF, p.middle, 0.10f);
            c2 = blend(0xFFF3F1FF, p.end, 0.10f);
            c3 = blend(0xFFF7F6FF, p.start, 0.08f);
        } else {
            c0 = blend(0xFF04060F, p.end, 0.08f);
            c1 = blend(0xFF0A1128, p.middle, 0.10f);
            c2 = blend(0xFF0D1733, p.start, 0.08f);
            c3 = blend(0xFF070B1A, p.end, 0.06f);
        }
        skyShader = new LinearGradient(0, 0, 0, h,
                new int[]{c0, c1, c2, c3},
                new float[]{0f, 0.35f, 0.72f, 1f}, Shader.TileMode.CLAMP);
        blobRadius = maxDim * 0.62f;
        int ba1 = light ? 76 : 112;
        int ba2 = light ? 30 : 46;
        blobStart = new RadialGradient(0, 0, blobRadius,
                new int[]{withAlpha(p.start, ba1), withAlpha(p.start, ba2), withAlpha(p.start, 0)},
                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP);
        blobMid = new RadialGradient(0, 0, blobRadius,
                new int[]{withAlpha(p.middle, ba1), withAlpha(p.middle, ba2), withAlpha(p.middle, 0)},
                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP);
        blobEnd = new RadialGradient(0, 0, blobRadius,
                new int[]{withAlpha(p.end, ba1), withAlpha(p.end, ba2), withAlpha(p.end, 0)},
                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP);
        moonGlow = new RadialGradient(0, 0, 86f * density,
                new int[]{withAlpha(p.start, 85), withAlpha(p.start, 0)},
                null, Shader.TileMode.CLAMP);
        float sa = light ? 0.58f : 1f;
        int a1 = (int) (68 * sa), a2 = (int) (94 * sa), a3 = (int) (70 * sa);
        int a4 = (int) (64 * sa), a5 = (int) (88 * sa), a6 = (int) (58 * sa);
        int a7 = (int) (62 * sa), a8 = (int) (82 * sa), a9 = (int) (62 * sa);
        sheetShaders[0] = new LinearGradient(-w, -h, 2 * w, 2 * h,
                new int[]{withAlpha(p.start, 0), withAlpha(p.start, a1), withAlpha(p.middle, a2),
                        withAlpha(p.end, a3), withAlpha(p.end, 0)},
                new float[]{0f, 0.2f, 0.48f, 0.76f, 1f}, Shader.TileMode.CLAMP);
        sheetShaders[1] = new LinearGradient(-w, -h, 2 * w, 2 * h,
                new int[]{withAlpha(p.middle, 0), withAlpha(p.middle, a4), withAlpha(p.end, a5),
                        withAlpha(p.start, a6), withAlpha(p.start, 0)},
                new float[]{0f, 0.24f, 0.5f, 0.78f, 1f}, Shader.TileMode.CLAMP);
        sheetShaders[2] = new LinearGradient(-w, -h, 2 * w, 2 * h,
                new int[]{withAlpha(p.end, 0), withAlpha(p.end, a7), withAlpha(p.start, a8),
                        withAlpha(p.middle, a9), withAlpha(p.middle, 0)},
                new float[]{0f, 0.22f, 0.52f, 0.8f, 1f}, Shader.TileMode.CLAMP);
        curtainShader = new LinearGradient(0, 0, 0, h,
                new int[]{withAlpha(p.start, 0), withAlpha(p.start, (int) (58 * sa)),
                        withAlpha(p.middle, (int) (100 * sa)), withAlpha(p.end, (int) (66 * sa)),
                        withAlpha(p.end, 0)},
                new float[]{0f, 0.16f, 0.5f, 0.78f, 1f}, Shader.TileMode.CLAMP);
        if (light) {
            hillShader = new LinearGradient(0, h * 0.84f, 0, h,
                    new int[]{withAlpha(p.end, 0), withAlpha(p.end, 46),
                            withAlpha(blend(0xFFEFF4FF, p.end, 0.14f), 235)},
                    null, Shader.TileMode.CLAMP);
            vignette = new RadialGradient(w * 0.5f, h * 0.45f, maxDim * 0.86f,
                    new int[]{0x00000000, 0x00000000, 0x22000000},
                    new float[]{0f, 0.56f, 1f}, Shader.TileMode.CLAMP);
        } else {
            hillShader = new LinearGradient(0, h * 0.84f, 0, h,
                    new int[]{0x00060A18, 0xCC060A18, 0xFF04070F}, null, Shader.TileMode.CLAMP);
            vignette = new RadialGradient(w * 0.5f, h * 0.45f, maxDim * 0.86f,
                    new int[]{0x00000000, 0x00000000, 0x77000000},
                    new float[]{0f, 0.56f, 1f}, Shader.TileMode.CLAMP);
        }
        buildHills();
        buildMoon();
        buildGlowLayer();
        built = true;
    }

    private void buildGlowLayer() {
        try {
            glowW = Math.max(64, w / 6);
            glowH = Math.max(64, h / 6);
            if (glowBmp != null && !glowBmp.isRecycled()) glowBmp.recycle();
            glowBmp = Bitmap.createBitmap(glowW, glowH, Bitmap.Config.ARGB_8888);
            glowCanvas = new Canvas(glowBmp);
            glowPixels = new int[glowW * glowH];
            glowTmp = new int[glowW * glowH];
        } catch (Throwable t) {
            glowBmp = null;
            glowCanvas = null;
        }
    }

    private void buildHills() {
        farHill.reset();
        nearHill.reset();
        int n = 36;
        for (int i = 0; i <= n; i++) {
            float xf = i / (float) n;
            float x = xf * w;
            float y1 = h * (0.885f + 0.018f * (float) Math.sin(xf * 7.3f + 0.8f)
                    + 0.010f * (float) Math.sin(xf * 17f + 2.1f));
            if (i == 0) {
                farHill.moveTo(0, h);
                farHill.lineTo(x, y1);
            } else farHill.lineTo(x, y1);
            float y2 = h * (0.93f + 0.016f * (float) Math.sin(xf * 5.2f + 2.4f)
                    + 0.008f * (float) Math.sin(xf * 13f + 0.4f));
            if (i == 0) {
                nearHill.moveTo(0, h);
                nearHill.lineTo(x, y2);
            } else nearHill.lineTo(x, y2);
        }
        farHill.lineTo(w, h);
        farHill.close();
        nearHill.lineTo(w, h);
        nearHill.close();
    }

    private void buildMoon() {
        float mx = w * 0.80f, my = h * 0.10f, mr = 12f * density;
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
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private static int blend(int a, int b, float t) {
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        int r = (int) (ar + (br - ar) * t);
        int g = (int) (ag + (bg - ag) * t);
        int bl = (int) (ab + (bb - ab) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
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
        brush.setStyle(Paint.Style.FILL);
        brush.setShader(null);
        brush.setAlpha(255);

        // 1) 夜空底色
        brush.setShader(skyShader);
        c.drawRect(0, 0, w, h, brush);

        // 2) 5 团大光斑在整屏漂移（mesh gradient）
        for (int i = 0; i < BLOB_COUNT; i++) {
            float ph = i * 1.9f;
            float bx = w * (0.5f + 0.42f * (float) Math.sin(t * (0.05f + 0.012f * i) + ph));
            float by = h * (0.5f + 0.40f * (float) Math.cos(t * (0.043f + 0.011f * i) + ph * 1.3f));
            Shader s = (i % 3 == 0) ? blobStart : (i % 3 == 1 ? blobMid : blobEnd);
            brush.setShader(s);
            c.save();
            c.translate(bx, by);
            c.drawCircle(0, 0, blobRadius, brush);
            c.restore();
        }

        // 3) 3 层超大斜向渐变薄纱缓慢旋转平移（Auroral 同款思路）
        for (int i = 0; i < SHEET_COUNT; i++) {
            float ph = i * 2.1f;
            float angle = (i - 1) * 14f + (float) Math.sin(t * 0.06f + ph) * 8f;
            float dx = (float) Math.sin(t * 0.05f + ph) * w * 0.10f;
            float dy = (float) Math.cos(t * 0.045f + ph * 1.4f) * h * 0.06f;
            c.save();
            c.rotate(angle, w * 0.5f, h * 0.5f);
            c.translate(dx, dy);
            brush.setShader(sheetShaders[i]);
            c.drawRect(-w, -h, 2 * w, 2 * h, brush);
            c.restore();
        }

        // 4) 极光幕帘（竖向渐变 + 左右摆动），离屏模糊后叠加
        drawCurtainsSoft(c, t);

        // 5) 星点、月牙、流星只在深色夜空显示
        if (!light) {
            brush.setShader(null);
            for (int i = 0; i < STAR_COUNT; i++) {
                float tw = 0.7f + 0.3f * (float) Math.sin(t * 1.4f + starP[i]);
                int a = (int) (starA[i] * tw * 255f);
                brush.setColor(withAlpha(0xFFFFFFFF, Math.max(0, Math.min(255, a))));
                c.drawCircle(starX[i] * w, starY[i] * h, starR[i] * density, brush);
            }

            c.save();
            c.translate(w * 0.80f, h * 0.10f);
            brush.setShader(moonGlow);
            c.drawCircle(0, 0, 86f * density, brush);
            c.restore();
            brush.setShader(null);
            brush.setColor(0xFFE9F5FF);
            brush.setAlpha(225);
            c.drawPath(moon, brush);

            drawShootingStar(c, t);
        }

        // 8) 底部山影
        brush.setAlpha(255);
        brush.setShader(hillShader);
        brush.setAlpha(190);
        c.drawPath(farHill, brush);
        brush.setAlpha(230);
        c.drawPath(nearHill, brush);

        // 9) 暗角
        brush.setShader(vignette);
        brush.setAlpha(255);
        c.drawRect(0, 0, w, h, brush);
        brush.setShader(null);
    }

    private void drawCurtainsSoft(Canvas c, float t) {
        if (glowBmp == null || glowCanvas == null || glowPixels == null) return;
        try {
            glowCanvas.drawColor(0, PorterDuff.Mode.CLEAR);
            glowCanvas.save();
            glowCanvas.scale(glowW / (float) w, glowH / (float) h);
            drawCurtains(glowCanvas, t);
            glowCanvas.restore();
            glowBmp.getPixels(glowPixels, 0, glowW, 0, 0, glowW, glowH);
            premultiply(glowPixels);
            boxBlur(glowPixels, glowTmp, glowW, glowH, 4);
            unpremultiply(glowPixels);
            glowBmp.setPixels(glowPixels, 0, glowW, 0, 0, glowW, glowH);
            c.drawBitmap(glowBmp, null, new Rect(0, 0, w, h), bmpPaint);
        } catch (Throwable ignored) {
        }
    }

    /** 转为预乘 alpha，避免模糊后透明边缘出现黑边。 */
    private static void premultiply(int[] px) {
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            int a = c >>> 24;
            if (a == 0) { px[i] = 0; continue; }
            int r = ((c >> 16) & 255) * a / 255;
            int g = ((c >> 8) & 255) * a / 255;
            int b = (c & 255) * a / 255;
            px[i] = (a << 24) | (r << 16) | (g << 8) | b;
        }
    }

    private static void unpremultiply(int[] px) {
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            int a = c >>> 24;
            if (a == 0) { px[i] = 0; continue; }
            int r = Math.min(255, ((c >> 16) & 255) * 255 / a);
            int g = Math.min(255, ((c >> 8) & 255) * 255 / a);
            int b = Math.min(255, (c & 255) * 255 / a);
            px[i] = (a << 24) | (r << 16) | (g << 8) | b;
        }
    }

    /** 可分离盒式模糊，每个通道独立做滑动窗口。 */
    private static void boxBlur(int[] px, int[] tmp, int w, int h, int radius) {
        int div = radius * 2 + 1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            int a = 0, r = 0, g = 0, b = 0;
            for (int i = -radius; i <= radius; i++) {
                int c = px[row + clamp(i, 0, w - 1)];
                a += c >>> 24;
                r += (c >> 16) & 255;
                g += (c >> 8) & 255;
                b += c & 255;
            }
            for (int x = 0; x < w; x++) {
                tmp[row + x] = ((a / div) << 24) | ((r / div) << 16) | ((g / div) << 8) | (b / div);
                int co = px[row + clamp(x - radius, 0, w - 1)];
                int ci = px[row + clamp(x + radius + 1, 0, w - 1)];
                a += (ci >>> 24) - (co >>> 24);
                r += ((ci >> 16) & 255) - ((co >> 16) & 255);
                g += ((ci >> 8) & 255) - ((co >> 8) & 255);
                b += (ci & 255) - (co & 255);
            }
        }
        for (int x = 0; x < w; x++) {
            int a = 0, r = 0, g = 0, b = 0;
            for (int i = -radius; i <= radius; i++) {
                int c = tmp[clamp(i, 0, h - 1) * w + x];
                a += c >>> 24;
                r += (c >> 16) & 255;
                g += (c >> 8) & 255;
                b += c & 255;
            }
            for (int y = 0; y < h; y++) {
                px[y * w + x] = ((a / div) << 24) | ((r / div) << 16) | ((g / div) << 8) | (b / div);
                int co = tmp[clamp(y - radius, 0, h - 1) * w + x];
                int ci = tmp[clamp(y + radius + 1, 0, h - 1) * w + x];
                a += (ci >>> 24) - (co >>> 24);
                r += ((ci >> 16) & 255) - ((co >> 16) & 255);
                g += ((ci >> 8) & 255) - ((co >> 8) & 255);
                b += (ci & 255) - (co & 255);
            }
        }
    }

    private static int clamp(int v, int min, int max) {
        return v < min ? min : (v > max ? max : v);
    }

    private void drawCurtains(Canvas c, float t) {
        brush.setStyle(Paint.Style.FILL);
        brush.setShader(curtainShader);
        brush.setAlpha(255);
        int n = curtainXs.length - 1;
        for (int i = 0; i < CURTAIN_COUNT; i++) {
            float baseX = w * (0.12f + 0.19f * i);
            float width = w * (0.09f + 0.035f * (i % 3));
            float phase = i * 1.7f;
            float amp = w * (0.045f + 0.015f * (i % 2));
            float freq = 1.1f + 0.25f * i;
            float top = -h * 0.04f, bottom = h * 0.94f;
            Path path = curtains[i];
            path.reset();
            for (int k = 0; k <= n; k++) {
                float y = top + (bottom - top) * k / n;
                float yf = y / h;
                curtainXs[k] = baseX
                        + amp * (float) Math.sin(yf * 6.283f * freq + t * 0.55f + phase)
                        + amp * 0.45f * (float) Math.sin(yf * 6.283f * freq * 2.1f - t * 0.38f + phase * 1.7f);
                float x = curtainXs[k] - width * 0.5f;
                if (k == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            for (int k = n; k >= 0; k--) {
                float y = top + (bottom - top) * k / n;
                path.lineTo(curtainXs[k] + width * 0.5f, y);
            }
            path.close();
            c.drawPath(path, brush);
        }
        brush.setShader(null);
        brush.setStyle(Paint.Style.FILL);
    }

    private void drawShootingStar(Canvas c, float t) {
        float period = 8f;
        long cycle = (long) (t / period);
        float k = (t - cycle * period) / 0.85f;
        if (k < 0f || k >= 1f) return;
        Random r = new Random(cycle * 31L + 7L);
        float sx = w * (0.06f + 0.55f * r.nextFloat());
        float sy = h * (0.06f + 0.20f * r.nextFloat());
        float dx = w * 0.38f, dy = h * 0.14f;
        float hx = sx + dx * k, hy = sy + dy * k;
        float tx = hx - dx * 0.16f, ty = hy - dy * 0.16f;
        int a = Math.max(0, Math.min(255, (int) ((1f - k) * 210f)));
        brush.setShader(null);
        brush.setStyle(Paint.Style.STROKE);
        brush.setStrokeCap(Paint.Cap.ROUND);
        brush.setStrokeWidth(1.8f * density);
        brush.setColor(withAlpha(0xFFFFFFFF, a));
        c.drawLine(tx, ty, hx, hy, brush);
        brush.setStyle(Paint.Style.FILL);
        brush.setColor(withAlpha(0xFFFFFFFF, Math.min(255, a + 45)));
        c.drawCircle(hx, hy, 1.7f * density, brush);
    }
}
