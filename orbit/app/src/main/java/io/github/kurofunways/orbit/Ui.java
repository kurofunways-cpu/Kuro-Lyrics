package io.github.kurofunways.orbit;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.*;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;

final class Ui {
    static final int BG = 0xff0b0d14, CARD = 0xff181b26, LINE = 0xff2a2e3e;
    static final int WHITE = 0xfff5f6ff, MUTED = 0xffafb4c9, LILAC = 0xffc5b4ff;
    static final int MINT = 0xffa5f1cf, RED = 0xffffa7ae, INK = 0xff121523;
    static final int WRAP = -2, FILL = -1;
    final Context c;
    Ui(Context context) { c = context; }
    int dp(float n) { return Math.round(n * c.getResources().getDisplayMetrics().density); }
    LinearLayout box(int direction) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(direction);
        if (direction == LinearLayout.HORIZONTAL) l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    LinearLayout column() { return box(LinearLayout.VERTICAL); }
    LinearLayout row() { return box(LinearLayout.HORIZONTAL); }
    void pad(View v, int x, int y) { v.setPadding(dp(x), dp(y), dp(x), dp(y)); }
    void gap(LinearLayout box, int size) { box.addView(new Space(c), dp(size), dp(size)); }
    void grow(LinearLayout box, View v) {
        box.addView(v, new LinearLayout.LayoutParams(0, WRAP, 1));
    }
    void line(LinearLayout box) {
        View divider = new View(c);
        divider.setBackgroundColor(LINE);
        box.addView(divider, FILL, 1);
    }
    GradientDrawable shape(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }
    TextView text(String label, int size, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        t.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        t.setLineSpacing(dp(2), 1f);
        return t;
    }
    void clickable(View v, int bg, int radius, View.OnClickListener action) {
        v.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x337f82ac),
                shape(bg, radius), shape(WHITE, radius)));
        v.setFocusable(true);
        v.setOnClickListener(action);
    }
    TextView button(String title, int tint, int fill, View.OnClickListener action) {
        TextView t = text(title, 14, tint, true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(48));
        pad(t, 12, 8);
        clickable(t, fill, 16, action);
        t.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View v,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(v, info);
                info.setClassName(Button.class.getName());
            }
        });
        return t;
    }

    // The orbit is drawn at the device's resolution, including very small windows.
    View sky() {
        return new View(c) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            final Drawable icon = c.getDrawable(R.drawable.orbit);
            RadialGradient glow;
            @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
                if (height > 0) glow = new RadialGradient(0, 0, height * 1.15f,
                        0x7d6955ec, 0x006955ec, Shader.TileMode.CLAMP);
            }
            @Override protected void onDraw(Canvas canvas) {
                float w = getWidth(), h = getHeight(), mid = w * .5f;
                canvas.translate(mid, h * .5f);
                p.setStyle(Paint.Style.FILL);
                p.setShader(glow);
                canvas.drawRect(-mid, -h, mid, h, p);
                p.setShader(null);
                for (int i = 1; i < 50; i++) {
                    float x = w * ((i * 73 % 107) / 107f - .5f);
                    float y = h * ((i * i * 17 % 97) / 97f - .5f);
                    p.setColor(i % 5 == 0 ? 0xb9c9b8ff : 0x60bfb5f5);
                    canvas.drawCircle(x, y, i % 5 == 0 ? dp(1.2f) : 1f, p);
                }
                canvas.rotate(-16);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(1));
                for (int i = 0; i < 3; i++) {
                    float a = h * (.71f + .27f * i), b = h * (.18f + .10f * i);
                    p.setColor(0x6bb4a8f4 - 0x1d000000 * i);
                    canvas.drawOval(-a, -b, a, b, p);
                }
                p.setStyle(Paint.Style.FILL);
                p.setColor(MINT);
                canvas.drawCircle(h * .71f, 0, dp(3), p);
                p.setColor(LILAC);
                canvas.drawCircle(-h * .98f, 0, dp(2), p);
                canvas.rotate(16);
                int r = (int)(h * .34f);
                icon.setBounds(-r, -r, r, r);
                icon.draw(canvas);
                p.setStyle(Paint.Style.STROKE);
                p.setColor(0x669788f5);
                canvas.drawCircle(0, 0, r, p);
            }
        };
    }
}
