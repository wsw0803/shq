package dev.aurora.studio;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import java.util.Random;

/** Original landscape in a 400 × 208 viewport. Only the curtains move. */
final class SkyView extends View {
    private static final Shader.TileMode CLAMP = Shader.TileMode.CLAMP;
    private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path[] curtains = new Path[45];
    private final Path moon = new Path();
    private final float[] stars = new float[80 * 3];
    private final Path far = ridge(0,141, 38,121, 61,129, 100,111, 156,145, 190,129,
            213,138, 249,118, 265,122, 301,94, 311,98, 323,89, 368,123, 400,112);
    private final Path near = ridge(0,130, 34,141, 46,139, 77,151, 132,165, 213,154,
            263,138, 280,129, 293,132, 340,111, 352,114, 400,85);
    private final Path front = ridge(0,146, 62,174, 115,182, 186,175, 248,161,
            275,163, 321,138, 337,140, 360,129, 400,118);
    private final Shader sky = new LinearGradient(0,0,0,208,
            new int[]{0xFF091433,0xFF253567,0xFF454478}, null,CLAMP);
    private final Shader shade = new LinearGradient(0,90,0,208,
            0x00050A1E,0xD9060A1A,CLAMP);
    private Appearance.Palette palette;
    private Shader curtain, glow, edge;
    private boolean playing;
    private long lastFrame, elapsed;

    SkyView(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        Random r = new Random(71);
        for (int i=0; i<stars.length; i+=3) {
            stars[i]=400*r.nextFloat(); stars[i+1]=125*r.nextFloat(); stars[i+2]=0.3f+r.nextFloat()*0.65f;
        }
        // Cache the shapes. Motion is one transform per frame, not a rebuild of 45 paths.
        for (int i=0; i<curtains.length; ++i) {
            float k=i/(curtains.length-1f);
            Path p = curtains[i] = new Path();
            p.moveTo(-22,62-76*k);
            p.cubicTo(85,168-74*k,118,15-47*k,206,68-28*k);
            p.cubicTo(294,121-9*k,282,147-102*k,427,4-80*k);
        }
        moon.moveTo(313,27);
        moon.cubicTo(293,23,290,59,322,46);
        moon.cubicTo(313,47,307,34,313,27);
        moon.close();
        setPalette(Appearance.Palette.AURORA);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        // Don't consume the rest of a tall ScrollView when its parent uses AT_MOST.
        int width = MeasureSpec.getSize(widthSpec);
        setMeasuredDimension(width, resolveSize(Math.round(width * .53f), heightSpec));
    }

    void setPalette(Appearance.Palette p) {
        if (p == palette) return;
        palette = p;
        curtain = new LinearGradient(15,105,375,15,
                new int[]{p.middle,p.start,p.middle,p.end,p.start},null,CLAMP);
        glow = new RadialGradient(300,98,190,p.end,p.end & 0xFFFFFF,CLAMP);
        edge = new RadialGradient(76,87,132,p.start,p.start & 0xFFFFFF,CLAMP);
        invalidate();
    }

    void play(boolean enable) {
        if (playing == enable) return;
        playing = enable;
        lastFrame = 0;
        invalidate();
    }

    private static Path ridge(int... xy) {
        Path p = new Path();
        p.moveTo(0,208);
        for (int i=0; i<xy.length; i+=2) p.lineTo(xy[i],xy[i+1]);
        p.lineTo(400,208);
        p.close();
        return p;
    }

    private void wash(Canvas c, Shader shader, int alpha) {
        brush.setShader(shader);
        brush.setAlpha(alpha);
        c.drawRect(0,0,400,208,brush);
        brush.setShader(null);
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (playing && isShown() && getWindowVisibility()==VISIBLE) {
            long now = SystemClock.uptimeMillis();
            if (lastFrame != 0) elapsed += Math.min(80, now - lastFrame);
            lastFrame = now;
            postInvalidateDelayed(33);
        }
        float t = (float)Math.sin(elapsed * Math.PI / 13000.0);
        c.save();
        c.scale(getWidth()/400f, getHeight()/208f);
        wash(c,sky,255);
        wash(c,glow,115);
        wash(c,edge,66);
        brush.setColor(0xB3FFFFFF);
        for (int i=0;i<stars.length;i+=3) c.drawCircle(stars[i],stars[i+1],stars[i+2],brush);
        brush.setColor(0xFFE2F8FF);
        c.drawPath(moon,brush);

        c.save();
        c.translate(8*t,-5*t);
        c.skew(0,.05f*t);
        brush.setStyle(Paint.Style.STROKE);
        brush.setShader(curtain);
        for (int i=curtains.length-1; i>=0; --i) {
            float k=i/(curtains.length-1f);
            brush.setStrokeWidth(i==0?1.4f:3.2f);
            brush.setAlpha(i==0?228:(int)(94*(1-k)*(1-k)));
            c.drawPath(curtains[i],brush);
        }
        c.restore();
        brush.setShader(null);
        brush.setStyle(Paint.Style.FILL);
        brush.setColor(0xFF394779); c.drawPath(far,brush);
        brush.setColor(0xFF202E57); c.drawPath(near,brush);
        brush.setColor(0xFF111D3E); c.drawPath(front,brush);
        wash(c,shade,255);
        c.restore();
    }
}
