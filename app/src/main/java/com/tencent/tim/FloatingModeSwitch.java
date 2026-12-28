package com.tencent.tim;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;

/**
 * 抓号 / 上号页面上的玻璃小球悬浮窗。
 *
 * 点一下在抓号 / 上号模式之间切换，按住可拖动；不抢键盘焦点，
 * 小球外的触摸照常落到 WebView / 输入区。用独立 Dialog 窗口实现，
 * 生命周期与当前页面绑定。
 */
public class FloatingModeSwitch {

    public interface Listener {
        void onModeSelected(String mode);
    }

    private static final String MODE_CAPTURE = "capture";
    private static final String MODE_LOGIN = "login";
    private static final String PREF_NAME = "myPrefs";
    private static final String KEY_BALL_X = "mode_ball_x";
    private static final String KEY_BALL_Y = "mode_ball_y";

    private final Activity activity;
    private final Listener listener;
    private final int touchSlop;
    private final int ballSize;
    private final int dp12;
    private final int dp64;

    private Dialog dialog;
    private Window window;
    private WindowManager.LayoutParams lp;
    private ImageView ballView;
    private String currentMode = MODE_CAPTURE;
    private int viewWidth;
    private int viewHeight;

    private float downRawX;
    private float downRawY;
    private int startX;
    private int startY;
    private boolean dragging;

    public FloatingModeSwitch(Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;
        float density = activity.getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
        ballSize = Math.round(52 * density);
        dp12 = Math.round(12 * density);
        dp64 = Math.round(64 * density);
    }

    public void show(String mode) {
        if (MODE_CAPTURE.equals(mode) || MODE_LOGIN.equals(mode)) {
            currentMode = mode;
        }
        if (dialog == null) {
            build();
        }
        updateBall();
        if (dialog != null && !dialog.isShowing()) {
            try {
                dialog.show();
                if (window != null) {
                    window.setLayout(WindowManager.LayoutParams.WRAP_CONTENT,
                            WindowManager.LayoutParams.WRAP_CONTENT);
                    View decor = window.getDecorView();
                    if (decor != null) {
                        decor.post(new Runnable() {
                            @Override
                            public void run() {
                                adjustToScreen();
                            }
                        });
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    public void dismiss() {
        savePosition();
        try {
            if (dialog != null && dialog.isShowing()) dialog.dismiss();
        } catch (Throwable ignored) {
        }
        dialog = null;
        window = null;
        lp = null;
        ballView = null;
    }

    private void build() {
        Dialog d = new Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        float density = activity.getResources().getDisplayMetrics().density;
        ballView = new ImageView(activity);
        ballView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        ballView.setBackground(makeBall(density));
        ballView.setClipToOutline(true);
        ballView.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        applyBallImage();
        ballView.setClickable(false);
        ballView.setFocusable(false);
        ballView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (lp == null || window == null) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        startX = lp.x;
                        startY = lp.y;
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downRawX;
                        float dy = e.getRawY() - downRawY;
                        if (!dragging && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                            dragging = true;
                        }
                        if (dragging) {
                            moveTo(startX + Math.round(dx), startY + Math.round(dy));
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        boolean wasDragging = dragging;
                        dragging = false;
                        savePosition();
                        if (!wasDragging && listener != null) {
                            String target = MODE_CAPTURE.equals(currentMode) ? MODE_LOGIN : MODE_CAPTURE;
                            listener.onModeSelected(target);
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        dragging = false;
                        savePosition();
                        return true;
                    default:
                        return false;
                }
            }
        });

        d.setContentView(ballView, new android.view.ViewGroup.LayoutParams(ballSize, ballSize));
        d.setCancelable(false);
        d.setCanceledOnTouchOutside(false);

        window = d.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams attrs = window.getAttributes();
            attrs.width = WindowManager.LayoutParams.WRAP_CONTENT;
            attrs.height = WindowManager.LayoutParams.WRAP_CONTENT;
            attrs.gravity = Gravity.TOP | Gravity.START;
            attrs.format = PixelFormat.TRANSLUCENT;
            attrs.dimAmount = 0f;
            attrs.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
            viewWidth = ballSize;
            viewHeight = ballSize;
            int[] screen = screenSize();
            int defX = Math.max(0, screen[0] - ballSize - dp12);
            int defY = Math.min(dp64, Math.max(0, screen[1] - ballSize));
            android.content.SharedPreferences sp =
                    activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            int sx = sp.getInt(KEY_BALL_X, defX);
            int sy = sp.getInt(KEY_BALL_Y, defY);
            attrs.x = Math.min(Math.max(sx, 0), Math.max(0, screen[0] - ballSize));
            attrs.y = Math.min(Math.max(sy, 0), Math.max(0, screen[1] - ballSize));
            window.setAttributes(attrs);
            lp = attrs;
        }
        dialog = d;
    }

    /** 半透明玻璃球：径向渐变 + 白色细描边，能透出底下的页面。 */
    private GradientDrawable makeBall(float density) {
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#66FFFFFF"), Color.parseColor("#26FFFFFF"), Color.parseColor("#14FFFFFF")});
        bg.setShape(GradientDrawable.OVAL);
        bg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        bg.setGradientRadius(ballSize / 2f);
        bg.setStroke(Math.max(1, Math.round(density)), Color.parseColor("#55FFFFFF"));
        return bg;
    }

    /** 优先读取 /storage/emulated/0/维/Gf.png，读不到就用内置的同名图片兜底。 */
    private void applyBallImage() {
        if (ballView == null) return;
        android.graphics.Bitmap bmp = null;
        try {
            java.io.File f = new java.io.File("/storage/emulated/0/维/Gf.png");
            if (f.exists() && f.canRead()) {
                bmp = android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath());
            }
        } catch (Throwable ignored) {
        }
        if (bmp != null) {
            ballView.setImageBitmap(bmp);
        } else {
            try {
                ballView.setImageResource(R.drawable.gf_ball);
            } catch (Throwable ignored) {
                ballView.setImageDrawable(null);
            }
        }
    }

    private void updateBall() {
        if (ballView == null) return;
        boolean capture = MODE_CAPTURE.equals(currentMode);
        ballView.setContentDescription(capture ? "当前抓号模式，点击切换到上号" : "当前上号模式，点击切换到抓号");
    }

    private void moveTo(int x, int y) {
        if (lp == null || window == null) return;
        int[] screen = screenSize();
        int maxX = Math.max(0, screen[0] - viewWidth);
        int maxY = Math.max(0, screen[1] - viewHeight);
        lp.x = Math.min(Math.max(x, 0), maxX);
        lp.y = Math.min(Math.max(y, 0), maxY);
        try {
            window.setAttributes(lp);
        } catch (Throwable ignored) {
        }
    }

    /** 取真实屏幕宽高（含状态栏 / 导航栏），用于小球全屏自由拖动。 */
    private int[] screenSize() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                android.graphics.Rect b = activity.getWindowManager().getCurrentWindowMetrics().getBounds();
                if (b.width() > 0 && b.height() > 0) {
                    return new int[]{b.width(), b.height()};
                }
            } catch (Throwable ignored) {
            }
        }
        DisplayMetrics dm = new DisplayMetrics();
        activity.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    private void savePosition() {
        if (lp == null) return;
        try {
            activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                    .putInt(KEY_BALL_X, lp.x)
                    .putInt(KEY_BALL_Y, lp.y)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    private void adjustToScreen() {
        if (window == null || lp == null || dialog == null || !dialog.isShowing()) return;
        View decor = window.getDecorView();
        int[] screen = screenSize();
        if (decor != null) {
            if (decor.getWidth() > 0) viewWidth = decor.getWidth();
            if (decor.getHeight() > 0) viewHeight = decor.getHeight();
        }
        int maxX = Math.max(0, screen[0] - viewWidth);
        int maxY = Math.max(0, screen[1] - viewHeight);
        int x = Math.min(Math.max(lp.x, 0), maxX);
        int y = Math.min(Math.max(lp.y, 0), maxY);
        if (x != lp.x || y != lp.y) {
            lp.x = x;
            lp.y = y;
            try {
                window.setAttributes(lp);
            } catch (Throwable ignored) {
            }
        }
    }
}
