package dev.aurora.studio;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsetsController;
import android.view.animation.OvershootInterpolator;
import android.widget.*;

import java.util.ArrayList;
import java.util.List;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** Standalone, offline appearance playground. All widgets are native Android views. */
public final class StudioActivity extends Activity {
    private final Appearance.Palette[] palettes = Appearance.Palette.values();
    private final RadioButton[] swatches = new RadioButton[palettes.length];
    private final RadioButton[] modes = new RadioButton[3];
    private final OvershootInterpolator spring = new OvershootInterpolator(1.1f);
    private final List<View> pressTargets = new ArrayList<>();
    private final GradientDrawable panel = new GradientDrawable();
    private final GradientDrawable clip = new GradientDrawable();
    private SharedPreferences preferences;
    private Appearance state;
    private ScrollView scroll;
    private FrameLayout hero;
    private SkyView sky;
    private RadioGroup themes, colors;
    private TextView heading, title, caption, colorLabel, motionLabel, motionHint, footer;
    private Button reset;
    private ImageButton playback;
    private Switch reduce;
    private Slider glass, radius;
    private View rule1, rule2;
    private boolean updating, active, quiet, dark;
    private int ink, secondary, accent, border;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        preferences = getSharedPreferences("appearance-v1", MODE_PRIVATE);
        state = Appearance.restore(preferences.getAll());
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        installInsets();
        LinearLayout content = column();
        scroll.addView(content, MATCH_PARENT, WRAP_CONTENT);
        content.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            int pad = Math.max(dp(16), (r-l-dp(500))/2);
            if (content.getPaddingLeft()!=pad) content.setPadding(pad,dp(14),pad,dp(20));
        });
        content.setPadding(dp(16),dp(14),dp(16),dp(20));
        addHeader(content);
        addLandscape(content);
        themes = group();
        addOptions(themes,modes,new String[]{"深色","浅色","跟随系统"});
        content.addView(themes, spaced(14));
        addSettings(content);
        footer = text("设置自动保存在本机",12,false);
        footer.setGravity(Gravity.CENTER);
        content.addView(footer,spaced(18));
        setContentView(scroll);
    }

    @SuppressWarnings("deprecation") // Insets on Android 8–10, edge-to-edge opt-in on 11–14.
    private void installInsets() {
        if (Build.VERSION.SDK_INT >= 30 && Build.VERSION.SDK_INT < 35) getWindow().setDecorFitsSystemWindows(false);
        scroll.setOnApplyWindowInsetsListener((v,i) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets b = i.getInsets(android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.displayCutout());
                v.setPadding(b.left,b.top,b.right,b.bottom);
            } else {
                v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),
                        i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());
            }
            return i;
        });
    }

    @SuppressWarnings("deprecation") // Only the fallback for API 26–29 uses system UI flags.
    private void tintSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = getWindow().getInsetsController();
            int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (controller != null) controller.setSystemBarsAppearance(dark ? 0 : mask, mask);
        } else {
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (!dark) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
    }

    private void addHeader(LinearLayout parent) {
        LinearLayout bar = row();
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.ic_aurora);
        bar.addView(mark,dp(31),dp(31));
        heading = text("外观与动效",23,true);
        heading.setPadding(dp(9),0,dp(4),0);
        bar.addView(heading, flexible());
        reset = new Button(this);
        reset.setMinWidth(0); reset.setMinimumWidth(0);
        reset.setText("重置"); reset.setTextSize(14);
        reset.setPadding(dp(15),0,dp(15),0);
        pressable(reset);
        reset.setOnClickListener(v -> {
            state = new Appearance();
            commit();
            Toast.makeText(this,"已恢复默认外观",Toast.LENGTH_SHORT).show();
        });
        bar.addView(reset,WRAP_CONTENT,dp(48));
        parent.addView(bar);
    }

    private void addLandscape(LinearLayout parent) {
        hero = new FrameLayout(this) {
            @Override protected void onMeasure(int width, int height) {
                super.onMeasure(width,height);
                // A single MATCH_PARENT child is not always remeasured by FrameLayout.
                sky.measure(MeasureSpec.makeMeasureSpec(getMeasuredWidth(),MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(getMeasuredHeight(),MeasureSpec.EXACTLY));
            }
        };
        clip.setColor(0xFF10172A);
        hero.setBackground(clip);
        hero.setClipToOutline(true);
        sky = new SkyView(this);
        hero.addView(sky,MATCH_PARENT,MATCH_PARENT);
        LinearLayout overlay = row();
        overlay.setPadding(dp(21),dp(16),dp(17),dp(18));
        LinearLayout labels = column();
        caption = text("",11,true); caption.setLetterSpacing(.20f); caption.setTextColor(0xFFD4E7FF);
        title = text("",26,true); title.setTextColor(Color.WHITE);
        labels.addView(caption); labels.addView(title);
        overlay.addView(labels,flexible());
        playback = new ImageButton(this);
        playback.setBackground(round(0x30FFFFFF,24,0x66FFFFFF));
        playback.setColorFilter(Color.WHITE);
        pressable(playback);
        playback.setOnClickListener(v -> { state.paused=!state.paused; commit(); });
        overlay.addView(playback,dp(48),dp(48));
        hero.addView(overlay,new FrameLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT,Gravity.BOTTOM));
        hero.setMinimumHeight(dp(176));
        parent.addView(hero,spaced(14));
    }

    private void addSettings(LinearLayout parent) {
        LinearLayout card = column();
        card.setBackground(panel);
        card.setPadding(dp(18),dp(10),dp(18),dp(16));
        parent.addView(card,spaced(14));
        LinearLayout paletteRow = row();
        colorLabel = labeled("氛围色",R.drawable.ic_palette);
        colors = group();
        colors.setPadding(0,0,0,0);
        String[] names = new String[palettes.length];
        for (int i=0; i<names.length; ++i) names[i]=palettes[i].title;
        addOptions(colors,swatches,names);
        Configuration config = getResources().getConfiguration();
        if (config.screenWidthDp<360 || config.fontScale>1.3f) {
            paletteRow.setOrientation(LinearLayout.VERTICAL);
            paletteRow.addView(colorLabel,MATCH_PARENT,WRAP_CONTENT);
            paletteRow.addView(colors,MATCH_PARENT,WRAP_CONTENT);
        } else {
            paletteRow.addView(colorLabel,flexible());
            paletteRow.addView(colors,dp(192),WRAP_CONTENT);
        }
        card.addView(paletteRow);
        rule1 = rule(card);
        glass = new Slider(card,R.string.glass_title,R.drawable.ic_layers,0,100,
                R.string.glass_value,n -> state.glass=n);
        radius = new Slider(card,R.string.radius_title,R.drawable.ic_corners,Appearance.MIN_RADIUS,
                Appearance.MAX_RADIUS,R.string.radius_value,n -> state.radius=n);
        rule2 = rule(card);
        LinearLayout motion = row();
        LinearLayout description = column();
        motionLabel = labeled("减弱动效",R.drawable.ic_motion);
        motionHint = text("",13,false);
        if (config.fontScale <= 1.3f) motionHint.setPaddingRelative(dp(30),0,0,0);
        description.addView(motionLabel);
        description.addView(motionHint,spaced(3));
        motion.addView(description,flexible());
        reduce = new Switch(this);
        reduce.setContentDescription("减弱动效");
        reduce.setShowText(false);
        reduce.setSwitchMinWidth(dp(48));
        reduce.setOnCheckedChangeListener((v,checked) -> {
            if (!updating) { state.reduce = checked; commit(); }
        });
        motion.addView(reduce,WRAP_CONTENT,dp(48));
        motion.setOnClickListener(v -> { if (reduce.isEnabled()) reduce.toggle(); });
        card.addView(motion,spaced(14));
    }

    private void addOptions(RadioGroup group, RadioButton[] views, String[] labels) {
        boolean forMode = views == modes;
        for (int i=0;i<views.length;i++) {
            RadioButton button = new RadioButton(this);
            views[i] = button;
            button.setId(View.generateViewId());
            button.setButtonDrawable(null);
            button.setGravity(Gravity.CENTER);
            button.setMinHeight(dp(48));
            button.setPadding(0,0,0,0);
            button.setTextSize(14);
            if (forMode) {
                button.setText(labels[i]);
                if (i==Appearance.SYSTEM && getResources().getConfiguration().fontScale>1.3f) {
                    button.setText("系统");
                    button.setContentDescription(labels[i]);
                }
            }
            else button.setContentDescription(labels[i]);
            pressable(button);
            group.addView(button,new RadioGroup.LayoutParams(0,WRAP_CONTENT,1f));
        }
        group.setOnCheckedChangeListener((g,id) -> {
            if (updating || id==View.NO_ID) return;
            int index=g.indexOfChild(g.findViewById(id));
            if (index<0) return;
            if (forMode) state.mode=index; else state.palette=palettes[index];
            commit();
        });
    }

    private final class Slider implements SeekBar.OnSeekBarChangeListener {
        final TextView name, value;
        final SeekBar seek;
        final int format;
        final java.util.function.IntConsumer change;
        Slider(LinearLayout card,int label,int icon,int min,int max,int format,java.util.function.IntConsumer change) {
            this.format=format; this.change=change;
            LinearLayout top=row();
            name=labeled(getString(label),icon); value=text("",15,true);
            value.setFontFeatureSettings("tnum");
            top.addView(name,flexible()); top.addView(value,WRAP_CONTENT,WRAP_CONTENT);
            card.addView(top,spaced(12));
            seek = new SeekBar(StudioActivity.this);
            seek.setMin(min); seek.setMax(max);
            seek.setSplitTrack(false);
            seek.setContentDescription(getString(label));
            seek.setPadding(dp(15),0,dp(15),0);
            seek.setThumbTintList(null);
            seek.setProgressTintList(null);
            seek.setProgressBackgroundTintList(null);
            GradientDrawable thumb = round(Color.WHITE,11,0xFFE4EDFF);
            thumb.setSize(dp(21),dp(21));
            seek.setThumb(thumb);
            seek.setThumbOffset(dp(10));
            seek.setOnSeekBarChangeListener(this);
            card.addView(seek,MATCH_PARENT,dp(48));
        }
        void show(int n) {
            styleLabel(name); value.setTextColor(accent);
            GradientDrawable fill = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{state.palette.start,state.palette.middle});
            fill.setCornerRadius(dp(3));
            ClipDrawable progress = new ClipDrawable(fill,Gravity.START,ClipDrawable.HORIZONTAL);
            LayerDrawable track = new LayerDrawable(new Drawable[]{round(border,3,0),progress});
            track.setId(0,android.R.id.background);
            track.setId(1,android.R.id.progress);
            for(int i=0;i<2;i++) {
                track.setLayerHeight(i,dp(6));
                track.setLayerGravity(i,Gravity.CENTER_VERTICAL|Gravity.FILL_HORIZONTAL);
            }
            seek.setProgressDrawable(track);
            seek.setProgress(n); value.setText(getString(format,n));
        }
        public void onProgressChanged(SeekBar bar,int n,boolean user) {
            if (!user || updating) return;
            change.accept(n); value.setText(getString(format,n));
            updateGlass();
            if (!bar.isPressed()) save();
        }
        public void onStartTrackingTouch(SeekBar bar) {}
        public void onStopTrackingTouch(SeekBar bar) { save(); }
    }

    private void render() {
        updating = true;
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        dark = state.dark(night);
        boolean systemQuiet = !ValueAnimator.areAnimatorsEnabled();
        quiet = state.reduceMotion(systemQuiet);
        updatePressEffects();
        Appearance.Palette p=state.palette;
        ink = dark ? 0xFFF5F7FF : 0xFF101933;
        secondary = dark ? 0xFFBEC9E4 : 0xFF455171;
        border = dark ? 0x38D1DFFF : 0x32324772;
        accent = dark ? p.nightInk : p.dayInk;
        tintSystemBars();
        int base = dark ? 0xFF090E20 : 0xFFEFF4FF;
        scroll.setBackground(new LayerDrawable(new GradientDrawable[]{round(base,0,0),
                bloom(p.middle,.12f,.42f,95),bloom(p.end,.94f,.08f,82),bloom(p.start,1,.86f,59)}));
        heading.setTextColor(ink); styleLabel(colorLabel); styleLabel(motionLabel);
        motionHint.setTextColor(secondary); footer.setTextColor(secondary);
        reset.setTextColor(ink); reset.setBackground(round(dark?0x18FFFFFF:0x77FFFFFF,24,border));
        sky.setPalette(p);
        sky.play(active && state.animateSky(systemQuiet));
        title.setText(p.title); caption.setText(p.name());
        playback.setVisibility(quiet?View.GONE:View.VISIBLE);
        playback.setImageResource(state.paused?android.R.drawable.ic_media_play:android.R.drawable.ic_media_pause);
        playback.setContentDescription(state.paused?"播放流光":"暂停流光");
        themes.setBackground(round(dark?0x77090D21:0x95FFFFFF,19,border));
        for (int i=0;i<modes.length;i++) {
            boolean selected = i==state.mode;
            modes[i].setTextColor(selected?ink:secondary);
            modes[i].setTypeface(Typeface.DEFAULT,selected?Typeface.BOLD:Typeface.NORMAL);
            modes[i].setBackground(selected?round(alpha(accent,dark?68:35),15,border):null);
        }
        themes.check(modes[state.mode].getId());
        for (int i=0;i<palettes.length;i++) swatches[i].setBackground(swatch(palettes[i],p==palettes[i]));
        colors.check(swatches[p.ordinal()].getId());
        glass.show(state.glass); radius.show(state.radius);
        rule1.setBackgroundColor(border); rule2.setBackgroundColor(border);
        updateGlass();
        motionHint.setText(systemQuiet?"系统已关闭动画":"关闭流光与按压回弹");
        reduce.setEnabled(!systemQuiet);
        reduce.setChecked(quiet);
        reduce.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        reduce.setTrackTintList(ColorStateList.valueOf(quiet?accent:(dark?0xFF556287:0xFF8792AB)));
        if (quiet) reduce.jumpDrawablesToCurrentState();
        updating = false;
    }

    private void updateGlass() {
        panel.setColor(alpha(dark?0xFF10192F:Color.WHITE, 250-state.glass*2));
        panel.setStroke(dp(1),border);
        panel.setCornerRadius(dp(state.radius));
        clip.setCornerRadius(dp(state.radius));
        hero.invalidateOutline();
    }

    private void commit() { render(); save(); }
    private void save() {
        preferences.edit().putInt("mode",state.mode).putString("palette",state.palette.name())
                .putInt("glass",state.glass).putInt("radius",state.radius)
                .putBoolean("paused",state.paused).putBoolean("reduce",state.reduce).apply();
    }
    @Override protected void onResume() {
        super.onResume(); active=true; render();
        if (!quiet) {
            scroll.setAlpha(.74f); scroll.setTranslationY(dp(7));
            scroll.animate().alpha(1f).translationY(0).setDuration(190).start();
        }
    }
    @Override protected void onPause() {
        active=false; sky.play(false); save();
        scroll.animate().cancel(); scroll.setAlpha(1f); scroll.setTranslationY(0);
        super.onPause();
    }

    private void pressable(View view) {
        view.setStateListAnimator(null);
        pressTargets.add(view);
    }

    // Keep click dispatch with the platform: touch, keyboard and TalkBack share one action.
    private void updatePressEffects() {
        for (View v : pressTargets) {
            if (quiet) {
                v.setStateListAnimator(null);
                v.setScaleX(1f); v.setScaleY(1f);
            } else if (v.getStateListAnimator()==null) {
                StateListAnimator animator = new StateListAnimator();
                animator.addState(new int[]{android.R.attr.state_pressed},scaleTo(v,.94f,75));
                ObjectAnimator release = scaleTo(v,1f,240);
                release.setInterpolator(spring);
                animator.addState(new int[0],release);
                v.setStateListAnimator(animator);
            }
        }
    }

    private ObjectAnimator scaleTo(View view,float scale,int duration) {
        ObjectAnimator animation = ObjectAnimator.ofPropertyValuesHolder(view,
                PropertyValuesHolder.ofFloat(View.SCALE_X,scale),
                PropertyValuesHolder.ofFloat(View.SCALE_Y,scale));
        animation.setDuration(duration);
        return animation;
    }

    private GradientDrawable bloom(int color,float x,float y,int opacity) {
        GradientDrawable g=new GradientDrawable();
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setColors(new int[]{alpha(color,opacity),alpha(color,0)});
        g.setGradientCenter(x,y); g.setGradientRadius(dp(310));
        return g;
    }
    private LayerDrawable swatch(Appearance.Palette p,boolean selected) {
        GradientDrawable ring=round(0,24,0);
        ring.setShape(GradientDrawable.OVAL);
        if (selected) ring.setStroke(dp(2),ink);
        GradientDrawable fill=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{p.start,p.middle,p.end});
        fill.setShape(GradientDrawable.OVAL);
        LayerDrawable icon=new LayerDrawable(new GradientDrawable[]{ring,fill});
        for(int i=0;i<2;i++) {
            int size=dp(i==0?38:28);
            icon.setLayerSize(i,size,size);icon.setLayerGravity(i,Gravity.CENTER);
        }
        return icon;
    }
    private RadioGroup group() {
        RadioGroup g=new RadioGroup(this); g.setOrientation(RadioGroup.HORIZONTAL);
        g.setPadding(dp(4),dp(4),dp(4),dp(4)); return g;
    }
    private LinearLayout row() {
        LinearLayout l=new LinearLayout(this); l.setGravity(Gravity.CENTER_VERTICAL); return l;
    }
    private LinearLayout column() {
        LinearLayout l=new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l;
    }
    private TextView text(String s,int size,boolean bold) {
        TextView label=new TextView(this); label.setText(s); label.setTextSize(size);
        if(bold) label.setTypeface(Typeface.DEFAULT_BOLD);
        return label;
    }
    private TextView labeled(String s,int icon) {
        TextView label=text(s,16,true);
        label.setCompoundDrawablePadding(dp(10));
        label.setCompoundDrawablesRelativeWithIntrinsicBounds(icon,0,0,0);
        return label;
    }
    private void styleLabel(TextView label) {
        label.setTextColor(ink);
        label.setCompoundDrawableTintList(ColorStateList.valueOf(accent));
    }
    private View rule(LinearLayout parent) {
        View v=new View(this); LinearLayout.LayoutParams lp=spaced(7); lp.height=dp(1); parent.addView(v,lp); return v;
    }
    private LinearLayout.LayoutParams spaced(int top) {
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT);
        lp.topMargin=dp(top); return lp;
    }
    private LinearLayout.LayoutParams flexible() { return new LinearLayout.LayoutParams(0,WRAP_CONTENT,1); }
    private GradientDrawable round(int color,int r,int stroke) {
        GradientDrawable d=new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(r));
        if(stroke!=0) d.setStroke(dp(1),stroke); return d;
    }
    private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private static int alpha(int color,int alpha) { return (color & 0x00FFFFFF) | (alpha<<24); }
}
