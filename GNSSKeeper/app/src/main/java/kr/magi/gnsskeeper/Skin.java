package kr.magi.gnsskeeper;

import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;

/** v0.4 '글래스 콕핏' 색·유리판(S700 DRIVE 와 같은 계열). */
final class Skin {
    static final int BG = 0xFF050A14, TEXT = 0xFFF4F7FA, SUB = 0xFFB4C0CD, LINE = 0x40A0B9D2, RED = 0xFFFF6B57;
    static Typeface regular = Typeface.DEFAULT, bold = Typeface.DEFAULT_BOLD;
    private Skin() { }
    static int accent(KeeperModel.Accent a) {
        switch (a) { case ORANGE: return 0xFFFFA033; case GRAY: return 0xFF8FA6BA; default: return 0xFF4FE3E8; }
    }
    static int alpha(int c, int a) { return Color.argb(a, Color.red(c), Color.green(c), Color.blue(c)); }
    static GradientDrawable glass(float radiusPx, int strokePx) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0x40566B85, 0x2A2B3A50, 0x33334560});
        g.setCornerRadius(radiusPx); g.setStroke(strokePx, 0x4DA9C0D8);
        return g;
    }
}
