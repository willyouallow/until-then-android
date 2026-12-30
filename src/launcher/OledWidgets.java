package com.polychroma.untilthen;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;

/** Pure OLED minimalist custom widgets & crisp geometric vector line icons (zero external assets). */
public final class OledWidgets {
  private OledWidgets() {}

  // Pure OLED monochrome palette + twilight micro-accents
  public static final int BLACK = 0xFF000000;
  public static final int SURFACE = 0xFF0B0B0F;
  public static final int SURFACE_ALT = 0xFF13131A;
  public static final int CAPSULE_BG = 0xFF09090D;
  public static final int BORDER = 0xFF1E1E26;
  public static final int BORDER_STRONG = 0xFF2B2B36;
  public static final int DIVIDER = 0xFF17171E;
  public static final int WHITE = 0xFFFFFFFF;
  public static final int TEXT_PRIMARY = 0xFFF4F4F6;
  public static final int TEXT_SECONDARY = 0xFF8E8E98;
  public static final int TEXT_MUTED = 0xFF5C5C66;
  public static final int DOT_AMBER = 0xFFE0A458;
  public static final int DOT_INDIGO = 0xFF6B73F5;
  public static final int DANGER = 0xFFEF4444;

  public static final int ICON_SLIDERS = 1;
  public static final int ICON_CHIP = 2;
  public static final int ICON_GLOBE = 3;
  public static final int ICON_FOLDER = 4;
  public static final int ICON_GAUGE = 5;
  public static final int ICON_BACK = 6;
  public static final int ICON_PLAY = 7;
  public static final int ICON_PLUS = 8;
  public static final int ICON_CLOSE = 9;

  public static int dp(Context ctx, float v) {
    return (int) (v * ctx.getResources().getDisplayMetrics().density + 0.5f);
  }

  public static GradientDrawable rect(Context ctx, int fill, int stroke, float radiusDp) {
    GradientDrawable gd = new GradientDrawable();
    gd.setColor(fill);
    gd.setCornerRadius(radiusDp * ctx.getResources().getDisplayMetrics().density);
    if (stroke != 0) {
      gd.setStroke(Math.max(1, dp(ctx, 1f)), stroke);
    }
    return gd;
  }

  public static View hairlineH(Context ctx) {
    View v = new View(ctx);
    v.setBackgroundColor(DIVIDER);
    v.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.max(1, dp(ctx, 1f))));
    return v;
  }

  public static View hairlineV(Context ctx) {
    View v = new View(ctx);
    v.setBackgroundColor(BORDER);
    v.setLayoutParams(new LinearLayout.LayoutParams(Math.max(1, dp(ctx, 1f)), -1));
    return v;
  }

  public static View dot(Context ctx, int color, float sizeDp) {
    View v = new View(ctx);
    int sz = dp(ctx, sizeDp);
    GradientDrawable gd = new GradientDrawable();
    gd.setShape(GradientDrawable.OVAL);
    gd.setColor(color);
    v.setBackground(gd);
    v.setMinimumWidth(sz);
    v.setMinimumHeight(sz);
    v.setLayoutParams(new LinearLayout.LayoutParams(sz, sz));
    return v;
  }

  /** Subtle warm amber -> twilight indigo gradient accent bar. */
  public static View twilightBar(Context ctx) {
    View v = new View(ctx);
    GradientDrawable gd =
        new GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT, new int[] {0xFFE4A85E, 0xFF6B74F2});
    gd.setCornerRadius(dp(ctx, 3f));
    v.setBackground(gd);
    return v;
  }

  /** Thin minimalist horizontal progress bar for import/patching. */
  public static final class OledProgressBar extends View {
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();
    private int progress = -1; // -1 = indeterminate

    public OledProgressBar(Context ctx) {
      super(ctx);
      trackPaint.setColor(0xFF1A1A22);
      fillPaint.setColor(WHITE);
    }

    public void setProgressValue(int value) {
      this.progress = value;
      invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
      float w = getWidth(), h = getHeight(), r = h / 2f;
      rf.set(0, 0, w, h);
      c.drawRoundRect(rf, r, r, trackPaint);
      if (progress < 0) {
        float t = ((System.currentTimeMillis() % 1200L) / 1200f);
        float seg = w * 0.30f;
        float x = (w + seg) * t - seg;
        rf.set(Math.max(0, x), 0, Math.min(w, x + seg), h);
        c.drawRoundRect(rf, r, r, fillPaint);
        postInvalidateDelayed(24);
      } else {
        float frac = Math.max(0f, Math.min(1f, progress / 1000f));
        if (frac > 0f) {
          rf.set(0, 0, w * frac, h);
          c.drawRoundRect(rf, r, r, fillPaint);
        }
      }
    }
  }

  /** Crisp geometric vector icon drawn directly on Canvas. */
  public static final class IconView extends View {
    private final int icon;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();
    private final Path path = new Path();
    private float strokeDp = 1.6f;

    public IconView(Context ctx, int icon, int color) {
      super(ctx);
      this.icon = icon;
      p.setColor(color);
      p.setStyle(Paint.Style.STROKE);
      p.setStrokeCap(Paint.Cap.ROUND);
      p.setStrokeJoin(Paint.Join.ROUND);
      fillP.setColor(color);
      fillP.setStyle(Paint.Style.FILL);
    }

    public void setColor(int color) {
      p.setColor(color);
      fillP.setColor(color);
      invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
      float w = getWidth(), h = getHeight();
      float s = Math.min(w, h);
      float cx = w / 2f, cy = h / 2f;
      p.setStrokeWidth(Math.max(1.5f, strokeDp * getResources().getDisplayMetrics().density));

      switch (icon) {
        case ICON_SLIDERS: {
          float l = cx - s * 0.36f, r = cx + s * 0.36f;
          float[] ys = {cy - s * 0.24f, cy, cy + s * 0.24f};
          float[] kx = {cx + s * 0.10f, cx - s * 0.14f, cx + s * 0.16f};
          float kr = s * 0.085f;
          for (int i = 0; i < 3; i++) {
            c.drawLine(l, ys[i], kx[i] - kr, ys[i], p);
            c.drawLine(kx[i] + kr, ys[i], r, ys[i], p);
            c.drawCircle(kx[i], ys[i], kr, p);
          }
          break;
        }
        case ICON_CHIP: {
          float b = s * 0.24f;
          rf.set(cx - b, cy - b, cx + b, cy + b);
          c.drawRoundRect(rf, s * 0.06f, s * 0.06f, p);
          float ib = s * 0.10f;
          rf.set(cx - ib, cy - ib, cx + ib, cy + ib);
          c.drawRoundRect(rf, s * 0.02f, s * 0.02f, p);
          float pin = s * 0.11f;
          float[] offs = {-s * 0.12f, 0f, s * 0.12f};
          for (float o : offs) {
            c.drawLine(cx + o, cy - b, cx + o, cy - b - pin, p);
            c.drawLine(cx + o, cy + b, cx + o, cy + b + pin, p);
            c.drawLine(cx - b, cy + o, cx - b - pin, cy + o, p);
            c.drawLine(cx + b, cy + o, cx + b + pin, cy + o, p);
          }
          break;
        }
        case ICON_GLOBE: {
          float r = s * 0.36f;
          c.drawCircle(cx, cy, r, p);
          c.drawLine(cx - r, cy, cx + r, cy, p);
          rf.set(cx - r * 0.48f, cy - r, cx + r * 0.48f, cy + r);
          c.drawOval(rf, p);
          break;
        }
        case ICON_FOLDER: {
          path.reset();
          float l = cx - s * 0.36f, r = cx + s * 0.36f;
          float t = cy - s * 0.26f, b = cy + s * 0.28f;
          path.moveTo(l, t + s * 0.06f);
          path.lineTo(l + s * 0.24f, t + s * 0.06f);
          path.lineTo(l + s * 0.34f, t + s * 0.15f);
          path.lineTo(r, t + s * 0.15f);
          path.lineTo(r, b);
          path.lineTo(l, b);
          path.close();
          c.drawPath(path, p);
          break;
        }
        case ICON_GAUGE: {
          float r = s * 0.34f;
          rf.set(cx - r, cy - r * 0.85f, cx + r, cy + r * 1.15f);
          c.drawArc(rf, 160, 220, false, p);
          c.drawLine(cx, cy + r * 0.18f, cx + r * 0.48f, cy - r * 0.32f, p);
          c.drawCircle(cx, cy + r * 0.18f, s * 0.06f, fillP);
          break;
        }
        case ICON_BACK: {
          float l = cx - s * 0.28f, r = cx + s * 0.28f;
          c.drawLine(l, cy, r, cy, p);
          c.drawLine(l, cy, l + s * 0.20f, cy - s * 0.20f, p);
          c.drawLine(l, cy, l + s * 0.20f, cy + s * 0.20f, p);
          break;
        }
        case ICON_PLAY: {
          path.reset();
          float dx = s * 0.28f, dy = s * 0.32f;
          path.moveTo(cx - dx * 0.7f, cy - dy);
          path.lineTo(cx + dx * 1.1f, cy);
          path.lineTo(cx - dx * 0.7f, cy + dy);
          path.close();
          c.drawPath(path, fillP);
          break;
        }
        case ICON_PLUS: {
          float r = s * 0.28f;
          c.drawLine(cx - r, cy, cx + r, cy, p);
          c.drawLine(cx, cy - r, cx, cy + r, p);
          break;
        }
        case ICON_CLOSE: {
          float r = s * 0.22f;
          c.drawLine(cx - r, cy - r, cx + r, cy + r, p);
          c.drawLine(cx + r, cy - r, cx - r, cy + r, p);
          break;
        }
      }
    }
  }

  /** Minimalist monochrome OLED pill switch (white fill + black ring when ON). */
  public static final class OledSwitch extends View {
    public interface Listener {
      void onChanged(boolean checked);
    }

    private boolean checked;
    private Listener listener;
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();

    public OledSwitch(Context ctx, boolean initial, Listener listener) {
      super(ctx);
      this.checked = initial;
      this.listener = listener;
      strokePaint.setStyle(Paint.Style.STROKE);
      setClickable(true);
      setOnClickListener(
          v -> {
            checked = !checked;
            invalidate();
            if (this.listener != null) this.listener.onChanged(checked);
          });
    }

    public void setChecked(boolean v) {
      this.checked = v;
      invalidate();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
      setMeasuredDimension(dp(getContext(), 48), dp(getContext(), 28));
    }

    @Override
    protected void onDraw(Canvas c) {
      float density = getResources().getDisplayMetrics().density;
      float pad = 1.5f * density;
      float w = getWidth(), h = getHeight();
      float r = (h - pad * 2f) / 2f;
      rf.set(pad, pad, w - pad, h - pad);

      if (checked) {
        trackPaint.setColor(WHITE);
        c.drawRoundRect(rf, r, r, trackPaint);
        float thumbR = r - 3.5f * density;
        float tx = w - pad - r;
        thumbPaint.setColor(BLACK);
        c.drawCircle(tx, h / 2f, thumbR, thumbPaint);
        thumbPaint.setColor(WHITE);
        c.drawCircle(tx, h / 2f, thumbR * 0.45f, thumbPaint);
      } else {
        trackPaint.setColor(0xFF0E0E13);
        c.drawRoundRect(rf, r, r, trackPaint);
        strokePaint.setColor(BORDER_STRONG);
        strokePaint.setStrokeWidth(1.2f * density);
        c.drawRoundRect(rf, r, r, strokePaint);
        float thumbR = r - 3.5f * density;
        float tx = pad + r;
        thumbPaint.setColor(0xFF282833);
        c.drawCircle(tx, h / 2f, thumbR, thumbPaint);
        strokePaint.setColor(0xFF4A4A58);
        c.drawCircle(tx, h / 2f, thumbR, strokePaint);
      }
    }
  }

  /** Sleek slim OLED slider with pure white fill & circular thumb (50%..100%, step 5%). */
  public static final class OledSlider extends View {
    public interface Listener {
      void onValueChanged(int value, boolean done);
    }

    private final int minVal, maxVal, step;
    private int value;
    private final Listener listener;
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public OledSlider(Context ctx, int minVal, int maxVal, int step, int initial, Listener l) {
      super(ctx);
      this.minVal = minVal;
      this.maxVal = maxVal;
      this.step = step;
      this.value = initial;
      this.listener = l;
      trackPaint.setColor(0xFF252530);
      trackPaint.setStrokeCap(Paint.Cap.ROUND);
      fillPaint.setColor(WHITE);
      fillPaint.setStrokeCap(Paint.Cap.ROUND);
      thumbPaint.setColor(WHITE);
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
      int w = MeasureSpec.getSize(wSpec);
      setMeasuredDimension(w, dp(getContext(), 32));
    }

    @Override
    protected void onDraw(Canvas c) {
      float d = getResources().getDisplayMetrics().density;
      float thumbR = 7.5f * d;
      float startX = thumbR + 2f * d;
      float endX = getWidth() - thumbR - 2f * d;
      if (endX <= startX) return;
      float cy = getHeight() / 2f;
      float frac = (float) (value - minVal) / (float) Math.max(1, maxVal - minVal);
      frac = Math.max(0f, Math.min(1f, frac));
      float tx = startX + (endX - startX) * frac;

      trackPaint.setStrokeWidth(2.6f * d);
      fillPaint.setStrokeWidth(2.8f * d);
      c.drawLine(startX, cy, endX, cy, trackPaint);
      c.drawLine(startX, cy, tx, cy, fillPaint);
      c.drawCircle(tx, cy, thumbR, thumbPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
      int action = ev.getActionMasked();
      if (action == MotionEvent.ACTION_DOWN
          || action == MotionEvent.ACTION_MOVE
          || action == MotionEvent.ACTION_UP) {
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        float d = getResources().getDisplayMetrics().density;
        float thumbR = 7.5f * d;
        float startX = thumbR + 2f * d;
        float endX = getWidth() - thumbR - 2f * d;
        float frac = (ev.getX() - startX) / Math.max(1f, endX - startX);
        frac = Math.max(0f, Math.min(1f, frac));
        int raw = minVal + Math.round(frac * (maxVal - minVal) / (float) step) * step;
        raw = Math.max(minVal, Math.min(maxVal, raw));
        boolean changed = raw != value;
        value = raw;
        if (changed) invalidate();
        if (listener != null && (changed || action == MotionEvent.ACTION_UP)) {
          listener.onValueChanged(value, action == MotionEvent.ACTION_UP);
        }
        return true;
      }
      return super.onTouchEvent(ev);
    }
  }

  public interface StringConsumer {
    void accept(String value);
  }

  /** Segmented pill capsule matching the OLED mockup (active = white pill, black text). */
  public static LinearLayout segmentedCapsule(
      Context ctx,
      String[] values,
      String[] labels,
      String selected,
      boolean equalWeight,
      StringConsumer onSelect) {
    LinearLayout capsule = new LinearLayout(ctx);
    capsule.setOrientation(LinearLayout.HORIZONTAL);
    capsule.setGravity(Gravity.CENTER_VERTICAL);
    capsule.setBackground(rect(ctx, CAPSULE_BG, BORDER_STRONG, 20));
    int pad = dp(ctx, 3);
    capsule.setPadding(pad, pad, pad, pad);

    for (int i = 0; i < values.length; i++) {
      final String val = values[i];
      boolean active = val.equals(selected);
      TextView item = new TextView(ctx);
      item.setText(labels[i]);
      item.setGravity(Gravity.CENTER);
      item.setSingleLine(true);
      item.setTextSize(12.5f);
      item.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
      item.setTextColor(active ? BLACK : TEXT_SECONDARY);
      item.setBackground(active ? rect(ctx, WHITE, 0, 17) : null);
      item.setPadding(dp(ctx, equalWeight ? 8 : 13), dp(ctx, 6), dp(ctx, equalWeight ? 8 : 13), dp(ctx, 6));
      item.setOnClickListener(v -> onSelect.accept(val));
      LinearLayout.LayoutParams lp =
          equalWeight
              ? new LinearLayout.LayoutParams(0, dp(ctx, 34), 1f)
              : new LinearLayout.LayoutParams(-2, dp(ctx, 30));
      capsule.addView(item, lp);
    }
    return capsule;
  }

  /** Crisp solid white or outlined dark pill action button with optional leading vector icon. */
  public static LinearLayout pillAction(
      Context ctx, int icon, String text, boolean primaryWhite, Runnable onClick) {
    LinearLayout btn = new LinearLayout(ctx);
    btn.setOrientation(LinearLayout.HORIZONTAL);
    btn.setGravity(Gravity.CENTER);
    btn.setBackground(
        rect(
            ctx,
            primaryWhite ? WHITE : SURFACE,
            primaryWhite ? 0 : BORDER_STRONG,
            22));
    btn.setPadding(dp(ctx, 18), dp(ctx, 9), dp(ctx, 20), dp(ctx, 9));
    int fg = primaryWhite ? BLACK : TEXT_PRIMARY;

    if (icon != 0) {
      IconView iv = new IconView(ctx, icon, fg);
      LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16));
      ilp.rightMargin = dp(ctx, 8);
      btn.addView(iv, ilp);
    }
    TextView tv = new TextView(ctx);
    tv.setText(text);
    tv.setTextColor(fg);
    tv.setTextSize(13.5f);
    tv.setTypeface(Typeface.DEFAULT_BOLD);
    tv.setSingleLine(true);
    btn.addView(tv);

    btn.setClickable(true);
    btn.setOnClickListener(v -> onClick.run());
    return btn;
  }
}
