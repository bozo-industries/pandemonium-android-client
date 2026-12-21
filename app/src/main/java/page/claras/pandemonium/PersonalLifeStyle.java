package page.claras.pandemonium;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.widget.Button;
import android.widget.EditText;

/** Native counterparts to the semantic tokens in the shared Pandemonium theme. */
final class PersonalLifeStyle {
    final boolean light;
    final int page, panel, line, text, muted, accent, accentDeep, accentSoft, accentBorder;
    final int input, control, status, good, warn, bad;
    private final float density;

    PersonalLifeStyle(boolean light, float density) {
        this.light = light;
        this.density = density;
        page = light ? 0xfffbf9fe : 0xff0f0b16;
        panel = light ? Color.WHITE : 0xff15101d;
        line = light ? 0xffddd6e8 : 0xff38284f;
        text = light ? 0xff1c1724 : 0xfff4efff;
        muted = light ? 0xff6f6879 : 0xffc7bdd6;
        accent = light ? 0xff7c3aed : 0xffa78bfa;
        accentDeep = light ? 0xff4c1d95 : 0xffddd6fe;
        accentSoft = light ? 0xffede7ff : 0xff2e1f4e;
        accentBorder = light ? 0xffc8b8ea : 0xff6d55a7;
        input = light ? Color.WHITE : 0xff120c1a;
        control = light ? Color.WHITE : 0xff20162e;
        status = light ? 0xfff7f4fb : 0xff1b1326;
        good = light ? 0xff14745f : 0xff6ee7b7;
        warn = light ? 0xff8a5a00 : 0xfffbbf24;
        bad = light ? 0xffa02835 : 0xfffda4af;
    }

    int dp(int value) { return Math.round(value * density); }

    GradientDrawable surface(int fill, int border, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        if (border != Color.TRANSPARENT) shape.setStroke(dp(1), border);
        return shape;
    }

    Drawable gradient() {
        return new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{accent, light ? 0xff8b5cf6 : 0xff818cf8, light ? 0xffdb2777 : 0xfff472b6});
    }

    void action(Button view, boolean primary) {
        styleButton(view, primary ? accentSoft : control,
            primary ? accentBorder : line, primary ? accentDeep : text, 8);
        view.setTextSize(15);
        view.setPadding(dp(13), dp(10), dp(13), dp(10));
        view.setGravity(android.view.Gravity.CENTER);
    }

    void tab(Button view, boolean selected) {
        styleButton(view, selected ? accentSoft : Color.TRANSPARENT,
            selected ? accentBorder : Color.TRANSPARENT, selected ? accentDeep : muted, 8);
        view.setTextColor(selected ? accentDeep : muted);
        view.setTextSize(13);
        view.setPadding(dp(3), dp(8), dp(3), dp(8));
    }

    void destination(Button view, boolean selected) {
        styleButton(view, selected ? accentSoft : Color.TRANSPARENT,
            Color.TRANSPARENT, selected ? accentDeep : muted, 12);
        view.setTextSize(11);
        view.setPadding(dp(2), dp(6), dp(2), dp(6));
    }

    void input(EditText view) {
        view.setBackground(focusSurface(input, line, 8));
        view.setTextColor(text);
        view.setHintTextColor(muted);
        view.setTextSize(16);
        view.setMinHeight(dp(48));
        view.setPadding(dp(12), dp(8), dp(12), dp(8));
    }

    private void styleButton(Button view, int fill, int border, int ink, int radius) {
        view.setAllCaps(false);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setMinWidth(0);
        view.setMinimumWidth(0);
        view.setMinHeight(dp(48));
        view.setMinimumHeight(dp(48));
        view.setStateListAnimator(null);
        view.setBackgroundTintList(null);
        view.setBackground(new RippleDrawable(
            ColorStateList.valueOf(light ? 0x247c3aed : 0x35a78bfa),
            focusSurface(fill, border, radius), surface(Color.WHITE, Color.TRANSPARENT, radius)));
        view.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
            new int[]{muted, ink}));
        view.setGravity(android.view.Gravity.CENTER);
    }

    private StateListDrawable focusSurface(int fill, int border, int radius) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, surface(fill, accent, radius));
        states.addState(new int[]{}, surface(fill, border, radius));
        return states;
    }
}
