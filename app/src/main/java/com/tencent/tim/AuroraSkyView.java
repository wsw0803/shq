package com.tencent.tim;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import java.util.Random;

/**
 * 极光天空背景：在 400×208 的视口里绘制夜空、星星、月牙、流动极光与三层山峦。
 * 从极光玻璃预览的 SkyView 移植：夜空渐变、光斑和极光幕帘铺满整屏，
 * 星星和月牙留在顶部，山峦锚定在屏幕底部。
 */
public class AuroraSkyView extends View {

    private static final Shader.TileMode CLAMP = Shader.TileMode.CLAMP;

    private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path[] curtains = new Path[45];
    /** 幕帘按屏幕尺寸变换后的缓存，避免每帧重建 45 条路径。 */
    private final Path[] deviceCurtains = new Path[45];
    private int cachedW, cachedH;
    private final Path moon = new Path();
    private final float[] stars = new float[80 * 3];
    private final Path far = ridge(0, 141, 38, 121, 61, 129, 100, 111, 156, 145, 190, 129,
            213, 138, 249, 118, 265, 122, 301, 94, 311, 98, 323, 89, 368, 123, 400, 112);
    private final Path near = ridge(0, 130, 34, 141, 46, 139, 77, 151, 132, 165, 213, 154,
            263, 138, 280, 129, 293, 132, 340, 111, 352, 114, 400, 85);
    private final Path front = ridge(0, 146, 62, 174, 115, 182, 186, 175, 248, 161,
            275, 163, 321, 138, 337, 140, 360, 129, 400, 118);
    private final Shader sky = new LinearGradient(0, 0, 0, 208,
            new int[]{0xFF091433, 0xFF253567, 0xFF454478}, null, CLAMP);
    private final Shader shade = new LinearGradient(0, 90, 0, 208,
            0x00050A1E, 0xD9060A1A, CLAMP);

    private Aurora.Palette palette;
    private Shader curtain, glow, edge;
    private boolean playing;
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
        for (int i = 0; i < stars.length; i += 3) {
            stars[i] = 400 * r.nextFloat();
            stars[i + 1] = 125 * r.nextFloat();
            stars[i + 2] = 0.3f + r.nextFloat() * 0.65f;
        }
        for (int i = 0; i < curtains.length; ++i) {
            float k = i / (curtains.length - 1f);
            Path p = curtains[i] = new Path();
            deviceCurtains[i] = new Path();
            p.moveTo(-22, 62 - 76 * k);
            p.cubicTo(85, 168 - 74 * k, 118, 15 - 47 * k, 206, 68 - 28 * k);
            p.cubicTo(294, 121 - 9 * k, 282, 147 - 102 * k, 427, 4 - 80 * k);
        }
        moon.moveTo(313, 27);
        moon.cubicTo(293, 23, 290, 59, 322, 46);
        moon.cubicTo(313, 47, 307, 34, 313, 27);
        moon.close();
        palette = Aurora.palette(context);
        buildShaders(palette);
    }

    public void setPalette(Aurora.Palette p) {
        if (p == null || p == palette) return;
        palette = p;
        buildShaders(p);
        invalidate();
    }

    private void buildShaders(Aurora.Palette p) {
        curtain = new LinearGradient(15, 105, 375, 15,
                new int[]{p.middle, p.start, p.middle, p.end, p.start}, null, CLAMP);
        glow = new RadialGradient(300, 98, 190, p.end, p.end & 0xFFFFFF, CLAMP);
        edge = new RadialGradient(76, 87, 132, p.start, p.start & 0xFFFFFF, CLAMP);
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
        // 弹窗等其它窗口拿到焦点时暂停刷新，回到本页再继续，避免后台空耗
        lastFrame = 0;
        invalidate();
    }

    private static Path ridge(int... xy) {
        Path p = new Path();
        p.moveTo(0, 208);
        for (int i = 0; i < xy.length; i += 2) p.lineTo(xy[i], xy[i + 1]);
        p.lineTo(400, 208);
        p.close();
        return p;
    }

    private void wash(Canvas c, Shader shader, int alpha) {
        brush.setShader(shader);
        brush.setAlpha(alpha);
        c.drawRect(0, 0, 400, 208, brush);
        brush.setShader(null);
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (playing && isShown() && getWindowVisibility() == VISIBLE && hasWindowFocus()) {
            long now = SystemClock.uptimeMillis();
            if (lastFrame != 0) elapsed += Math.min(80, now - lastFrame);
            lastFrame = now;
            postInvalidateDelayed(33);
        }
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float t = (float) Math.sin(elapsed * Math.PI / 13000.0);
        float sx = w / 400f;
        float sy = h / 208f;

        // 夜空渐变与两团氛围光斑铺满整屏
        c.save();
        c.scale(sx, sy);
        wash(c, sky, 255);
        wash(c, glow, 115);
        wash(c, edge, 66);
        c.restore();

        // 星星和月牙保持在顶部，按宽度等比缩放，不随屏幕高度变形
        brush.setColor(0xB3FFFFFF);
        brush.setStyle(Paint.Style.FILL);
        brush.setShader(null);
        brush.setAlpha(255);
        for (int i = 0; i < stars.length; i += 3) {
            c.drawCircle(stars[i] * sx, stars[i + 1] * sy, Math.max(1f, stars[i + 2] * sx), brush);
        }
        c.save();
        c.scale(sx, sx);
        brush.setColor(0xFFE2F8FF);
        c.drawPath(moon, brush);
        c.restore();

        // 极光幕帘按整屏尺寸变换，铺满全屏
        if (cachedW != w || cachedH != h) {
            Matrix m = new Matrix();
            m.setScale(sx, sy);
            for (int i = 0; i < curtains.length; i++) curtains[i].transform(m, deviceCurtains[i]);
            cachedW = w;
            cachedH = h;
        }

        c.save();
        c.translate(8 * t * sx, -5 * t * sy);
        c.skew(.05f * t * sx / sy, 0);
        brush.setStyle(Paint.Style.STROKE);
        brush.setShader(curtain);
        for (int i = deviceCurtains.length - 1; i >= 0; --i) {
            float k = i / (deviceCurtains.length - 1f);
            brush.setStrokeWidth((i == 0 ? 1.4f : 3.2f) * sx);
            brush.setAlpha(i == 0 ? 228 : (int) (94 * (1 - k) * (1 - k)));
            c.drawPath(deviceCurtains[i], brush);
        }
        c.restore();

        // 山峦锚定在屏幕底部，保持原比例
        c.save();
        c.translate(0, h - 208f * sx);
        c.scale(sx, sx);
        brush.setShader(null);
        brush.setStyle(Paint.Style.FILL);
        brush.setAlpha(255);
        brush.setColor(0xFF394779);
        c.drawPath(far, brush);
        brush.setColor(0xFF202E57);
        c.drawPath(near, brush);
        brush.setColor(0xFF111D3E);
        c.drawPath(front, brush);
        wash(c, shade, 255);
        c.restore();
    }
}
