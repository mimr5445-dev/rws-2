package studio.rakanws.atlas;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Locale;

/**
 * ATLAS · mobile-first geographic cinema studio (phase 1 prototype).
 *
 * The 3D scene is the primary surface. Every panel is a draggable bottom sheet with
 * three snap states, so the globe never shrinks to a postage stamp behind permanent
 * chrome. Touch targets are 44dp+, the layout re-solves for portrait and landscape,
 * and the timeline is the only always-visible control strip.
 */
public final class AtlasActivity extends Activity implements AtlasRenderer.Listener {

  private static final String TAG = "ATLAS";

  private static final int BG = 0xff060a11;
  private static final int PANEL = 0xf0141c28;
  private static final int PANEL_SOLID = 0xff121a25;
  private static final int EDGE = 0xff273449;
  private static final int ACCENT = 0xffe6b163;
  private static final int TEXT = 0xffe9eef7;
  private static final int MUTED = 0xff8b98ad;
  private static final int GOOD = 0xff7fd6a2;
  private static final int DANGER = 0xffff8080;

  private static final float[] SPEEDS = { 0.5f, 1f, 2f };

  private GLSurfaceView glView;
  private AtlasRenderer renderer;
  private FrameLayout root;
  private LinearLayout topBar, topStack, timeline, sheet, header, tabs, content;
  private ScrollView scroller;
  private TextView fpsChip, glChip, statusLine, coordChip, timeLabel, playButton, speedChip, sheetButton;
  private TextView livePos, liveTurret;
  private TextView countryChip, countryFly, countryWaypoint;
  private SeekBar seekBar;
  private LinearLayout countryRow;

  private final Handler main = new Handler(Looper.getMainLooper());
  private AtlasRenderer.State last = new AtlasRenderer.State();
  private int tab = 0;
  private float sheetHeight, headerHeight, maxTrans;
  private boolean scrubbing;
  private int speedIndex = 1;
  private boolean demo;
  private int openTab = -1;

  private float downX, downY, lastX, lastY, pinchStart;
  private long downTime;
  private boolean moved, pinching;

  // ------------------------------------------------------------------ setup --

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    getWindow().setStatusBarColor(BG);
    getWindow().setNavigationBarColor(BG);

    demo = getIntent() != null && getIntent().getBooleanExtra("demo", false);
    openTab = getIntent() != null ? getIntent().getIntExtra("tab", -1) : -1;

    root = new FrameLayout(this);
    root.setBackgroundColor(BG);

    glView = new GLSurfaceView(this);
    glView.setEGLContextClientVersion(3);
    glView.setEGLConfigChooser(8, 8, 8, 8, 16, 0);
    glView.setPreserveEGLContextOnPause(true);
    renderer = new AtlasRenderer(this, this);
    glView.setRenderer(renderer);
    glView.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
    glView.setOnTouchListener(touchListener);
    root.addView(glView, match());

    buildTopBar();
    buildTimeline();
    buildSheet();
    applyOrientation(getResources().getConfiguration());
    maxTrans = Math.max(0, sheetHeight - headerHeight);
    setSheetTranslation(maxTrans, false);

    root.setOnApplyWindowInsetsListener((v, insets) -> {
      int top = insets.getSystemWindowInsetTop();
      int bottom = insets.getSystemWindowInsetBottom();
      topBar.setPadding(dp(10), dp(8) + top, dp(10), dp(8));
      topStack.setPadding(0, 0, 0, 0);
      content.setPadding(dp(14), dp(6), dp(14), dp(14) + bottom);
      return insets;
    });

    setContentView(root);

    if (demo) {
      renderer.scenario.playing = true;
      renderer.scenario.turretSweep = true;
      renderer.look.followUnit = true;
      renderer.look.cinematicDrift = true;
      renderer.look.refresh();
      renderer.note("عرض تلقائي: الوحدة تسير والكاميرا تتابعها");
      setSheetTranslation(maxTrans, false);
    }
    if (getIntent() != null && getIntent().hasExtra("t")) {
      int t = getIntent().getIntExtra("t", 0);
      renderer.scenario.playing = false;
      renderer.scenario.time = t;
    }
    applyDebugFlags(getIntent() != null ? getIntent().getStringExtra("dbg") : null);
    if (openTab >= 0 && openTab < 4) {
      setTab(openTab);
      setSheetTranslation(0, false);
    }
  }

  /**
   * Capture-rig switches used by CI to isolate a rendering stage in a single
   * screenshot pass: --es dbg "nopost,nobump,nonight,noshadow,noborder,novig".
   */
  private void applyDebugFlags(String flags) {
    if (flags == null || flags.isEmpty()) return;
    for (String raw : flags.split(",")) {
      String f = raw.trim().toLowerCase(Locale.US);
      switch (f) {
        case "nopost": renderer.look.post = false; break;
        case "nobloom": renderer.look.bloom = 0f; break;
        case "novig": renderer.look.vignette = 0f; break;
        case "nobump": renderer.look.bump = 0f; break;
        case "nospec": renderer.look.specular = 0f; break;
        case "matte": renderer.look.matte = true; break;
        case "nonight": renderer.look.night = 0f; break;
        case "noshadow": renderer.look.shadows = false; break;
        case "noborder": renderer.look.borders = false; break;
        case "nomarker": if (renderer.units != null) renderer.units.showMarker = false; break;
        case "orbit":
          renderer.look.cinematicDrift = false;
          renderer.look.followUnit = false;
          renderer.look.autoOrbit = false;
          renderer.camera.altitude = 1.5f;
          renderer.camera.tilt = 38f;
          break;
        case "static":
          renderer.look.followUnit = true;
          renderer.look.cinematicDrift = false;
          renderer.camera.altitude = 0.28f;
          renderer.camera.tilt = 14f;
          break;
        default: break;
      }
    }
    renderer.note("dbg: " + flags);
    Log.i(TAG, "debug flags: " + flags);
  }

  @Override
  protected void onResume() {
    super.onResume();
    glView.onResume();
  }

  @Override
  protected void onPause() {
    super.onPause();
    glView.onPause();
    renderer.saveProject();
  }

  @Override
  public void onConfigurationChanged(Configuration config) {
    super.onConfigurationChanged(config);
    applyOrientation(config);
  }

  private FrameLayout.LayoutParams match() {
    return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
  }

  private int dp(float value) {
    return Math.round(value * getResources().getDisplayMetrics().density);
  }

  private GradientDrawable shape(int color, float radius, int stroke) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(color);
    g.setCornerRadius(dp(radius));
    if (stroke != 0) g.setStroke(dp(1), stroke);
    return g;
  }

  private TextView label(String text, float size, int color) {
    TextView t = new TextView(this);
    t.setText(text);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
    t.setGravity(Gravity.CENTER_VERTICAL);
    return t;
  }

  private TextView chip(String text, boolean active, Runnable action) {
    TextView t = label(text, 12f, active ? BG : TEXT);
    t.setGravity(Gravity.CENTER);
    t.setBackground(shape(active ? ACCENT : PANEL_SOLID, 9, EDGE));
    t.setPadding(dp(12), dp(9), dp(12), dp(9));
    t.setMinHeight(dp(40));
    t.setOnClickListener(v -> action.run());
    return t;
  }

  // ----------------------------------------------------------------- top bar --

  private void buildTopBar() {
    LinearLayout column = new LinearLayout(this);
    column.setOrientation(LinearLayout.VERTICAL);
    column.setBackground(shape(0xe60b1119, 12, EDGE));

    LinearLayout row = new LinearLayout(this);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);

    TextView title = label("أطلس · استوديو جغرافي", 15f, TEXT);
    title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    row.addView(title, titleLp);

    fpsChip = label("— إطار/ث", 11f, GOOD);
    fpsChip.setSingleLine(true);
    LinearLayout.LayoutParams fpsLp = new LinearLayout.LayoutParams(
      ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    fpsLp.setMargins(dp(8), 0, 0, 0);
    row.addView(fpsChip, fpsLp);

    LinearLayout row2 = new LinearLayout(this);
    row2.setOrientation(LinearLayout.HORIZONTAL);
    row2.setGravity(Gravity.CENTER_VERTICAL);
    glChip = label("جارٍ تشغيل المحرك…", 10f, MUTED);
    glChip.setSingleLine(true);
    glChip.setEllipsize(android.text.TextUtils.TruncateAt.END);
    row2.addView(glChip, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    coordChip = label("", 10f, MUTED);
    row2.addView(coordChip);

    column.addView(row);
    column.addView(row2);

    // Status is its own floating chip under the bar: the bar never has to grow
    // for a long message, and the message never clips at a rounded edge.
    statusLine = label("", 10.5f, TEXT);
    statusLine.setBackground(shape(0xd90b121a, 10, EDGE));
    statusLine.setPadding(dp(10), dp(5), dp(10), dp(5));
    statusLine.setMaxLines(2);
    statusLine.setVisibility(View.GONE);

    LinearLayout stack = new LinearLayout(this);
    stack.setOrientation(LinearLayout.VERTICAL);
    stack.addView(column, new LinearLayout.LayoutParams(
      ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
      ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    slp.gravity = Gravity.START;
    slp.topMargin = dp(6);
    stack.addView(statusLine, slp);

    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
      ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    lp.gravity = Gravity.TOP;
    lp.setMargins(dp(8), dp(6), dp(8), 0);
    topBar = column;
    topStack = stack;
    root.addView(stack, lp);
  }

  // ---------------------------------------------------------------- timeline --

  private void buildTimeline() {
    timeline = new LinearLayout(this);
    timeline.setOrientation(LinearLayout.HORIZONTAL);
    timeline.setGravity(Gravity.CENTER_VERTICAL);
    timeline.setBackground(shape(0xee0d141d, 12, EDGE));
    timeline.setPadding(dp(8), dp(4), dp(8), dp(4));

    playButton = chip("▶", true, this::togglePlay);
    playButton.setTextSize(15f);
    timeline.addView(playButton, new LinearLayout.LayoutParams(dp(46), dp(44)));

    seekBar = new SeekBar(this);
    seekBar.setMax(1000);
    seekBar.setPadding(0, dp(6), 0, dp(6));
    LinearLayout.LayoutParams seekLp = new LinearLayout.LayoutParams(0, dp(40), 1f);
    seekLp.setMargins(dp(6), 0, dp(6), 0);
    timeline.addView(seekBar, seekLp);
    seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      @Override
      public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
        if (!fromUser) return;
        scrubbing = false;
        final double t = progress / 1000.0 * last.duration;
        renderer.scenario.playing = false;
        runOnGl(() -> renderer.scenario.seek(t));
      }

      @Override
      public void onStartTrackingTouch(SeekBar bar) {
        scrubbing = true;
      }

      @Override
      public void onStopTrackingTouch(SeekBar bar) {
        scrubbing = false;
      }
    });

    timeLabel = label("0.0 / 26", 10f, MUTED);
    timeLabel.setGravity(Gravity.CENTER);
    timeline.addView(timeLabel, new LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT));

    speedChip = chip("1×", false, () -> {
      speedIndex = (speedIndex + 1) % SPEEDS.length;
      final float s = SPEEDS[speedIndex];
      speedChip.setText(s == Math.round(s) ? ((int) s) + "×" : s + "×");
      runOnGl(() -> renderer.scenario.speed = s);
    });
    timeline.addView(speedChip, new LinearLayout.LayoutParams(dp(46), dp(44)));

    sheetButton = chip("⌃", false, this::toggleSheet);
    sheetButton.setTextSize(15f);
    LinearLayout.LayoutParams sheetLp = new LinearLayout.LayoutParams(dp(42), dp(44));
    sheetLp.setMargins(dp(6), 0, 0, 0);
    timeline.addView(sheetButton, sheetLp);

    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
      ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    lp.gravity = Gravity.BOTTOM;
    lp.setMargins(dp(8), 0, dp(8), dp(82));
    root.addView(timeline, lp);
  }

  // ------------------------------------------------------------------- sheet --

  private void buildSheet() {
    sheet = new LinearLayout(this);
    sheet.setOrientation(LinearLayout.VERTICAL);

    GradientDrawable bg = new GradientDrawable();
    bg.setColor(PANEL);
    bg.setCornerRadii(new float[] { dp(18), dp(18), dp(18), dp(18), 0, 0, 0, 0 });
    bg.setStroke(dp(1), EDGE);
    sheet.setBackground(bg);

    header = new LinearLayout(this);
    header.setOrientation(LinearLayout.VERTICAL);

    LinearLayout handleRow = new LinearLayout(this);
    handleRow.setOrientation(LinearLayout.VERTICAL);
    handleRow.setGravity(Gravity.CENTER);
    handleRow.setPadding(0, dp(7), 0, dp(3));
    View handle = new View(this);
    handle.setBackground(shape(0xff39485f, 3, 0));
    handleRow.addView(handle, new LinearLayout.LayoutParams(dp(42), dp(4)));
    handleRow.setOnTouchListener(sheetDrag);
    header.addView(handleRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(22)));

    tabs = new LinearLayout(this);
    tabs.setOrientation(LinearLayout.HORIZONTAL);
    tabs.setPadding(dp(8), dp(2), dp(8), dp(6));
    String[] names = { "المشهد", "الوحدة", "المسار", "الإخراج" };
    for (int i = 0; i < names.length; i++) {
      final int index = i;
      TextView tabView = label(names[i], 12f, i == 0 ? BG : MUTED);
      tabView.setGravity(Gravity.CENTER);
      tabView.setBackground(shape(i == 0 ? ACCENT : 0x00000000, 8, i == 0 ? 0 : EDGE));
      tabView.setMinHeight(dp(38));
      tabView.setOnClickListener(v -> setTab(index));
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
      lp.setMargins(dp(3), 0, dp(3), 0);
      tabs.addView(tabView, lp);
    }
    header.addView(tabs, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
    sheet.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(66)));

    scroller = new ScrollView(this);
    scroller.setFillViewport(true);
    content = new LinearLayout(this);
    content.setOrientation(LinearLayout.VERTICAL);
    content.setPadding(dp(14), dp(8), dp(14), dp(18));
    scroller.addView(content, new LinearLayout.LayoutParams(
      ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    sheet.addView(scroller, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
      ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    lp.gravity = Gravity.BOTTOM;
    root.addView(sheet, lp);

    headerHeight = dp(66);
    setTab(0);
  }

  private final View.OnTouchListener sheetDrag = new View.OnTouchListener() {
    float startY;
    float startTrans;
    boolean dragging;

    @Override
    public boolean onTouch(View v, MotionEvent e) {
      switch (e.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
          startY = e.getRawY();
          startTrans = sheet.getTranslationY();
          dragging = true;
          return true;
        case MotionEvent.ACTION_MOVE:
          if (!dragging) return true;
          float ty = startTrans + (e.getRawY() - startY);
          setSheetTranslation(ty, false);
          return true;
        case MotionEvent.ACTION_UP:
        case MotionEvent.ACTION_CANCEL:
          if (!dragging) return true;
          dragging = false;
          boolean open = sheet.getTranslationY() < maxTrans * 0.5f;
          animateSheet(open ? 0 : maxTrans);
          return true;
        default:
          return false;
      }
    }
  };

  private void setSheetTranslation(float ty, boolean animate) {
    maxTrans = Math.max(0, sheetHeight - headerHeight);
    float clamped = Math.max(0, Math.min(maxTrans, ty));
    sheet.setTranslationY(clamped);
    if (animate) {
      animateSheet(clamped);
      return;
    }
    if (timeline != null && !isLandscape()) {
      timeline.setTranslationY(-(maxTrans - clamped));
    }
    if (sheetButton != null) {
      boolean open = clamped < maxTrans * 0.5f;
      sheetButton.setText(open ? "⌄" : "⌃");
    }
  }

  private void animateSheet(final float target) {
    ValueAnimator anim = ValueAnimator.ofFloat(sheet.getTranslationY(), target);
    anim.setDuration(240);
    anim.addUpdateListener(a -> setSheetTranslation((Float) a.getAnimatedValue(), false));
    anim.start();
  }

  private void toggleSheet() {
    boolean open = sheet.getTranslationY() < maxTrans * 0.5f;
    animateSheet(open ? maxTrans : 0);
  }

  private boolean isLandscape() {
    return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
  }

  private void applyOrientation(Configuration config) {
    int w = getResources().getDisplayMetrics().widthPixels;
    int h = getResources().getDisplayMetrics().heightPixels;
    boolean land = config.orientation == Configuration.ORIENTATION_LANDSCAPE;
    FrameLayout.LayoutParams sheetLp = (FrameLayout.LayoutParams) sheet.getLayoutParams();
    FrameLayout.LayoutParams timeLp = (FrameLayout.LayoutParams) timeline.getLayoutParams();
    if (land) {
      sheetHeight = Math.max(dp(300), h * 0.86f);
      sheetLp.gravity = Gravity.BOTTOM | Gravity.END;
      sheetLp.width = dp(360);
      sheetLp.height = (int) sheetHeight;
      sheetLp.setMargins(0, 0, dp(8), dp(8));
      timeLp.gravity = Gravity.BOTTOM | Gravity.START;
      timeLp.width = Math.max(dp(220), w - dp(380));
      timeLp.setMargins(dp(8), 0, dp(8), dp(8));
      timeline.setTranslationY(0);
    } else {
      sheetHeight = Math.max(dp(300), h * 0.58f);
      sheetLp.gravity = Gravity.BOTTOM;
      sheetLp.width = ViewGroup.LayoutParams.MATCH_PARENT;
      sheetLp.height = (int) sheetHeight;
      sheetLp.setMargins(0, 0, 0, 0);
      timeLp.gravity = Gravity.BOTTOM;
      timeLp.width = ViewGroup.LayoutParams.MATCH_PARENT;
      timeLp.setMargins(dp(8), 0, dp(8), dp(82));
    }
    sheet.setLayoutParams(sheetLp);
    timeline.setLayoutParams(timeLp);
    maxTrans = Math.max(0, sheetHeight - headerHeight);
    setSheetTranslation(Math.min(sheet.getTranslationY(), maxTrans), false);
  }

  // -------------------------------------------------------------------- tabs --

  private void setTab(int index) {
    tab = index;
    for (int i = 0; i < tabs.getChildCount(); i++) {
      TextView t = (TextView) tabs.getChildAt(i);
      boolean active = i == index;
      t.setTextColor(active ? BG : MUTED);
      t.setBackground(shape(active ? ACCENT : 0x00000000, 8, active ? 0 : EDGE));
    }
    rebuildPanel();
    if (maxTrans > 0 && sheet.getTranslationY() > 0) animateSheet(0);
  }

  private void rebuildPanel() {
    content.removeAllViews();
    livePos = null;
    liveTurret = null;
    if (tab == 0) scenePanel();
    else if (tab == 1) unitPanel();
    else if (tab == 2) routePanel();
    else exportPanel();
  }

  private void sectionTitle(String text) {
    TextView t = label(text, 13f, ACCENT);
    t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    t.setPadding(0, dp(12), 0, dp(4));
    content.addView(t);
  }

  private String statusText;
  private int statusSeq;
  private static final long STATUS_HOLD_MS = 4200;

  private void showStatus(String text, int color, boolean sticky) {
    if (text == null || text.isEmpty()) return;
    if (text.equals(statusText) && !sticky) return;
    statusText = text;
    statusLine.animate().cancel();
    statusLine.setAlpha(1f);
    statusLine.setText(text);
    statusLine.setTextColor(color);
    statusLine.setVisibility(View.VISIBLE);
    int seq = ++statusSeq;
    if (sticky) return;
    statusLine.removeCallbacks(hideStatus);
    statusLine.postDelayed(hideStatus, STATUS_HOLD_MS);
    hideStatus.seq = seq;
  }

  private final HideStatus hideStatus = new HideStatus();

  private final class HideStatus implements Runnable {
    int seq;

    @Override
    public void run() {
      if (seq != statusSeq) return;
      statusLine.animate().alpha(0f).setDuration(220).withEndAction(() -> {
        statusLine.setVisibility(View.GONE);
        statusLine.setAlpha(1f);
      }).start();
    }
  }

  private TextView note(String text) {
    TextView t = label(text, 11f, MUTED);
    t.setPadding(0, dp(2), 0, dp(4));
    content.addView(t);
    return t;
  }

  private LinearLayout row() {
    LinearLayout r = new LinearLayout(this);
    r.setOrientation(LinearLayout.HORIZONTAL);
    r.setGravity(Gravity.CENTER_VERTICAL);
    content.addView(r, new LinearLayout.LayoutParams(
      ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    return r;
  }

  private void actionRow(TextView... buttons) {
    LinearLayout r = row();
    for (int i = 0; i < buttons.length; i++) {
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(46), 1f);
      lp.setMargins(dp(3), dp(6), dp(3), dp(6));
      r.addView(buttons[i], lp);
    }
  }

  private interface ValueSink {
    void value(int v);
  }

  private TextView slider(String name, int min, int max, int value, String suffix, ValueSink sink) {
    LinearLayout head = row();
    TextView title = label(name, 12f, TEXT);
    head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    final TextView readout = label(value + suffix, 12f, ACCENT);
    head.addView(readout);
    SeekBar bar = new SeekBar(this);
    bar.setMax(max - min);
    bar.setProgress(Math.max(0, Math.min(max - min, value - min)));
    bar.setPadding(0, dp(4), 0, dp(4));
    bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      @Override
      public void onProgressChanged(SeekBar seek, int progress, boolean fromUser) {
        int v = min + progress;
        readout.setText(v + suffix);
        if (fromUser) sink.value(v);
      }

      @Override
      public void onStartTrackingTouch(SeekBar seek) {}

      @Override
      public void onStopTrackingTouch(SeekBar seek) {}
    });
    content.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)));
    return readout;
  }

  private interface FlagSink {
    void value(boolean on);
  }

  private TextView toggle(String name, boolean on, FlagSink sink) {
    final boolean[] state = { on };
    final TextView t = label((on ? "◉ " : "○ ") + name, 12f, on ? BG : TEXT);
    t.setGravity(Gravity.CENTER);
    t.setBackground(shape(on ? ACCENT : PANEL_SOLID, 9, EDGE));
    t.setMinHeight(dp(44));
    t.setPadding(dp(8), dp(8), dp(8), dp(8));
    t.setOnClickListener(v -> {
      state[0] = !state[0];
      t.setText((state[0] ? "◉ " : "○ ") + name);
      t.setTextColor(state[0] ? BG : TEXT);
      t.setBackground(shape(state[0] ? ACCENT : PANEL_SOLID, 9, EDGE));
      sink.value(state[0]);
    });
    return t;
  }

  private void toggleRow(TextView... toggles) {
    LinearLayout r = row();
    for (TextView t : toggles) {
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1f);
      lp.setMargins(dp(3), dp(4), dp(3), dp(4));
      r.addView(t, lp);
    }
  }

  // ------------------------------------------------------------------ panels --

  private void scenePanel() {
    sectionTitle("الكاميرا والمشهد");
    slider("زاوية الشمس", 0, 70, (int) renderer.look.sunElevation, "°", v -> {
      renderer.look.sunElevation = v;
      renderer.look.refresh();
    });
    slider("اتجاه الشمس", 0, 359, (int) renderer.look.sunAzimuth, "°", v -> {
      renderer.look.sunAzimuth = v;
      renderer.look.refresh();
    });
    slider("التعريض", 60, 180, (int) (renderer.look.exposure * 100), "%", v -> renderer.look.exposure = v / 100f);
    slider("مقياس الوحدة الرمزي", 2000, 20000, (int) renderer.look.symbolScale, "×", v -> {
      renderer.look.symbolScale = v;
      renderer.note("مقياس الوحدة: " + v + "×");
    });

    sectionTitle("الطبقات");
    toggleRow(
      toggle("الحدود", renderer.look.borders, v -> renderer.look.borders = v),
      toggle("الظلال", renderer.look.shadows, v -> renderer.look.shadows = v));
    toggleRow(
      toggle("أضواء الليل", renderer.look.night > 0.1f, v -> renderer.look.night = v ? 0.85f : 0f),
      toggle("دوران تلقائي", renderer.look.autoOrbit, v -> renderer.look.autoOrbit = v));

    sectionTitle("أدوات");
    actionRow(
      chip("لقطة PNG", false, () -> renderer.requestScreenshot()),
      chip("أعد المشهد", false, () -> {
        renderer.camera.flyTo(15.3694, 44.1910, 0.36f, 14f);
        renderer.note("أُعيد ضبط الكاميرا");
      }));
    actionRow(
      chip("اتبع الوحدة", false, () -> {
        renderer.look.followUnit = true;
        renderer.flyToUnit();
      }),
      chip("حرّر الدوران", false, () -> {
        renderer.look.followUnit = false;
        renderer.look.autoOrbit = false;
      }));

    note("اسحب بإصبع لتدوير الكرة، بذبذبتين للتقريب، ولمسة واحدة لتحديد دولة.");
  }

  private void unitPanel() {
    sectionTitle("الوحدة النشطة");
    note("دبابة قتال رئيسية · glTF 2.0 · " + last.triangles + " مثلث · عقدة دوّارة");
    livePos = note(String.format(Locale.US, "الموقع %.4f°, %.4f° · الارتفاع %.0f كم",
      last.lat, last.lon, last.altitude * Geodesy.R_METRES / 1000.0));

    sectionTitle("البرج");
    liveTurret = slider("زاوية البرج", 0, 359, (int) last.turretYaw, "°", v -> {
      renderer.scenario.turretSweep = false;
      runOnGl(() -> renderer.scenario.turretYaw = v);
    });
    toggleRow(toggle("مسح تلقائي للبرج", renderer.scenario.turretSweep, v -> {
      renderer.scenario.turretSweep = v;
    }));

    sectionTitle("التحكم");
    actionRow(
      chip("طِر إلى الوحدة", true, () -> renderer.flyToUnit()),
      chip("اتبعها", renderer.look.followUnit, () -> {
        renderer.look.followUnit = true;
        renderer.note("الكاميرا تتبع الوحدة");
      }));
    note("الوحدة تتحرك على مسار الدائرة العظمى، واتجاهها يُحسب من المسار نفسه، والظل يُعاد حسابه كل إطار.");
  }

  private void routePanel() {
    sectionTitle("الخط الزمني");
    slider("مدة السيناريو", 8, 120, (int) renderer.scenario.duration, " ث", v -> {
      runOnGl(() -> renderer.scenario.duration = v);
    });
    toggleRow(toggle("تكرار", renderer.scenario.loop, v -> {
      runOnGl(() -> renderer.scenario.loop = v);
    }));

    sectionTitle("نقاط المسار");
    Scenario.Waypoint[] points = renderer.scenario.snapshot;
    for (int i = 0; i < points.length; i++) {
      final int index = i;
      final Scenario.Waypoint w = points[i];
      LinearLayout r = row();
      TextView name = label((i + 1) + ". " + (w.label.isEmpty() ? "نقطة" : w.label), 12f, TEXT);
      r.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
      TextView coords = label(String.format(Locale.US, "%.2f, %.2f", w.lat, w.lon), 10f, MUTED);
      r.addView(coords);
      TextView remove = label("✕", 13f, DANGER);
      remove.setGravity(Gravity.CENTER);
      remove.setMinWidth(dp(40));
      remove.setMinHeight(dp(40));
      remove.setOnClickListener(v -> {
        runOnGl(() -> renderer.scenario.removeWaypoint(index));
        main.postDelayed(this::rebuildPanel, 120);
      });
      r.addView(remove);
    }
    note("النقاط الحالية: " + points.length + " · الطول " +
      String.format(Locale.US, "%,.0f كم", renderer.scenario.routeLengthMetres() / 1000.0));

    actionRow(
      chip("أضف موضع الوحدة", true, () -> {
        runOnGl(() -> renderer.addUnitPositionAsWaypoint());
        main.postDelayed(this::rebuildPanel, 120);
      }),
      chip("أضف الدولة المختارة", false, () -> {
        runOnGl(() -> renderer.addSelectedAsWaypoint());
        main.postDelayed(this::rebuildPanel, 120);
      }));
    actionRow(chip("امسح المسار", false, () -> {
      runOnGl(() -> {
        renderer.scenario.clearRoute();
      });
      main.postDelayed(this::rebuildPanel, 120);
    }), chip("أعد النقاط الافتراضية", false, () -> {
      runOnGl(() -> {
        renderer.scenario.clearRoute();
        renderer.scenario.addWaypoint(15.3694, 44.1910, "صنعاء");
        renderer.scenario.addWaypoint(14.5420, 44.2950, "رداع");
        renderer.scenario.addWaypoint(13.5795, 44.0209, "تعز");
        renderer.scenario.addWaypoint(12.7855, 45.0187, "عدن");
      });
      main.postDelayed(this::rebuildPanel, 120);
    }));
  }

  private void exportPanel() {
    sectionTitle("إنتاج الفيديو");
    note("المرحلة التالية: التصدير خارج الشاشة. الرسام نفسه يرسم إلى هدف نسيجي، " +
      "ثم يُقرأ كل إطار على ساعة ثابتة ويُمرَّر إلى MediaCodec ثم MediaMuxer مع صوت AAC.");
    note("لن يكون تسجيل شاشة: الأبعاد ومعدل الإطارات يُختاران، ويُعاد تشغيل السيناريو " +
      "بالسرعة المطلوبة بغض النظر عن سرعة الجهاز.");
    sectionTitle("المُخرجات المخططة");
    note("• 720p / 1080p / 1440p · 24 / 30 / 60 إطارًا\n• مزامنة صوت مع الصورة\n• انتقالات بين المشاهد\n• تعليق صوتي وموسيقى من مكتبة الجهاز");
    actionRow(chip("تصدير MP4 — قيد البناء", false, () -> toast("التصدير لم يُبنَ بعد؛ النموذج الحالي يثبت المحرك فقط.")));
    sectionTitle("عن هذا النموذج");
    note("هذا نموذج المرحلة الأولى: كرة أرضية حقيقية، حدود دول من Natural Earth، " +
      "مجسم glTF متحرك، ظل، وتوهج. الغرض إثبات المعمارية قبل بناء بقية الأنظمة.");
  }

  // --------------------------------------------------------------- behaviour --

  private void togglePlay() {
    final boolean play = !renderer.scenario.playing;
    runOnGl(() -> {
      if (play && renderer.scenario.time >= renderer.scenario.duration - 0.01) renderer.scenario.time = 0;
      renderer.scenario.playing = play;
    });
  }

  private void runOnGl(Runnable r) {
    glView.queueEvent(r);
  }

  private void toast(String text) {
    Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
  }

  private final View.OnTouchListener touchListener = new View.OnTouchListener() {
    @Override
    public boolean onTouch(View v, MotionEvent e) {
      switch (e.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
          downX = e.getX();
          downY = e.getY();
          lastX = downX;
          lastY = downY;
          downTime = System.currentTimeMillis();
          moved = false;
          pinching = false;
          return true;
        case MotionEvent.ACTION_POINTER_DOWN:
          if (e.getPointerCount() >= 2) {
            pinching = true;
            pinchStart = spacing(e);
          }
          return true;
        case MotionEvent.ACTION_MOVE:
          if (pinching && e.getPointerCount() >= 2) {
            float d = spacing(e);
            if (pinchStart > 1f && d > 1f) {
              final float factor = d / pinchStart;
              pinchStart = d;
              renderer.camera.zoom(factor);
            }
            moved = true;
            return true;
          }
          float dx = e.getX() - lastX;
          float dy = e.getY() - lastY;
          lastX = e.getX();
          lastY = e.getY();
          if (Math.abs(e.getX() - downX) > dp(6) || Math.abs(e.getY() - downY) > dp(6)) moved = true;
          if (moved) renderer.camera.orbit(dx, dy, glView.getWidth(), glView.getHeight());
          return true;
        case MotionEvent.ACTION_POINTER_UP:
          pinching = false;
          lastX = e.getX(0);
          lastY = e.getY(0);
          return true;
        case MotionEvent.ACTION_UP:
          if (!moved && System.currentTimeMillis() - downTime < 320) {
            renderer.requestPick(downX, downY);
          }
          return true;
        case MotionEvent.ACTION_CANCEL:
          return true;
        default:
          return false;
      }
    }
  };

  private float spacing(MotionEvent e) {
    if (e.getPointerCount() < 2) return 1f;
    float dx = e.getX(0) - e.getX(1);
    float dy = e.getY(0) - e.getY(1);
    return (float) Math.sqrt(dx * dx + dy * dy);
  }

  // ----------------------------------------------------------------- listener --

  @Override
  public void onState(final AtlasRenderer.State s) {
    main.post(() -> {
      last = s;
      if (s.error != null) {
        showStatus("خطأ المحرك: " + s.error, DANGER, true);
        Log.e(TAG, s.error);
      } else {
        showStatus(s.message, TEXT, false);
      }
      fpsChip.setText(String.format(Locale.US, "%.0f إطار/ث", s.fps) + (s.hdr ? " · HDR" : ""));
      glChip.setText(s.glVersion + " · " + rendererName(s.glRenderer));
      coordChip.setText(String.format(Locale.US, "%.2f°, %.2f°", s.lat, s.lon));
      if (livePos != null) {
        livePos.setText(String.format(Locale.US, "الموقع %.4f°, %.4f° · الارتفاع %.0f كم",
          s.lat, s.lon, s.altitude * Geodesy.R_METRES / 1000.0));
      }
      if (liveTurret != null && renderer.scenario.turretSweep) {
        liveTurret.setText(Math.round(s.turretYaw) + "°");
      }
      if (!scrubbing) {
        seekBar.setProgress((int) (1000.0 * s.time / Math.max(0.001, s.duration)));
      }
      timeLabel.setText(String.format(Locale.US, "%.1f/%.0f", s.time, s.duration));
      playButton.setText(s.playing ? "❚❚" : "▶");
      if (sheetButton != null) {
        boolean open = sheet.getTranslationY() < maxTrans * 0.5f;
        sheetButton.setText(open ? "⌄" : "⌃");
      }
    });
  }

  private String rendererName(String glRenderer) {
    if (glRenderer == null) return "—";
    if (glRenderer.length() > 26) return glRenderer.substring(0, 26);
    return glRenderer;
  }

  @Override
  public void onScreenshot(final Bitmap bitmap) {
    main.post(() -> {
      try {
        File dir = new File(getExternalFilesDir(null), "shots");
        if (!dir.exists()) dir.mkdirs();
        File file = new File(dir, "atlas-" + System.currentTimeMillis() + ".png");
        FileOutputStream out = new FileOutputStream(file);
        try {
          bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        } finally {
          out.close();
        }
        toast("حُفظت اللقطة: " + file.getAbsolutePath());
      } catch (Exception e) {
        toast("تعذّر حفظ اللقطة: " + e.getMessage());
      } finally {
        bitmap.recycle();
      }
    });
  }
}
