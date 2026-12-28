package com.tencent.tim;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowManager;
import android.widget.TextView;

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

    private final Activity activity;
    private final Listener listener;
    private final int touchSlop;
    private final int ballSize;
    private final int dp12;
    private final int dp64;

    private Dialog dialog;
    private Window window;
    private WindowManager.LayoutParams lp;
    private TextView ballView;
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
        ballView = new TextView(activity);
        ballView.setGravity(Gravity.CENTER);
        ballView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        ballView.setTypeface(Typeface.DEFAULT_BOLD);
        ballView.setTextColor(Color.parseColor("#F7F8FA"));
        ballView.setIncludeFontPadding(false);
        ballView.setBackground(makeBall(density));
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
                        if (!wasDragging && listener != null) {
                            String target = MODE_CAPTURE.equals(currentMode) ? MODE_LOGIN : MODE_CAPTURE;
                            listener.onModeSelected(target);
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        dragging = false;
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
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
            viewWidth = ballSize;
            viewHeight = ballSize;
            DisplayMetrics dm = activity.getResources().getDisplayMetrics();
            attrs.x = Math.max(0, dm.widthPixels - ballSize - dp12);
            attrs.y = dp64;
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

    private void updateBall() {
        if (ballView == null) return;
        boolean capture = MODE_CAPTURE.equals(currentMode);
        ballView.setText(capture ? "抓号" : "上号");
        ballView.setContentDescription(capture ? "当前抓号模式，点击切换到上号" : "当前上号模式，点击切换到抓号");
    }

    private void moveTo(int x, int y) {
        if (lp == null || window == null) return;
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        int maxX = Math.max(0, dm.widthPixels - viewWidth);
        int maxY = Math.max(0, dm.heightPixels - viewHeight);
        lp.x = Math.min(Math.max(x, 0), maxX);
        lp.y = Math.min(Math.max(y, 0), maxY);
        try {
            window.setAttributes(lp);
        } catch (Throwable ignored) {
        }
    }

    private void adjustToScreen() {
        if (window == null || lp == null || dialog == null || !dialog.isShowing()) return;
        View decor = window.getDecorView();
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        if (decor != null) {
            if (decor.getWidth() > 0) viewWidth = decor.getWidth();
            if (decor.getHeight() > 0) viewHeight = decor.getHeight();
        }
        int maxX = Math.max(0, dm.widthPixels - viewWidth);
        int maxY = Math.max(0, dm.heightPixels - viewHeight);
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
