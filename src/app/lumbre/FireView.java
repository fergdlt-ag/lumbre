package app.lumbre;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** The whole idea on one screen: the family around a fire. Hold the fire to talk; it grows with your voice. */
final class FireView extends View {
    static final class Seat {
        String name;
        int animal;
        boolean awake, speaking;
    }

    static final int CREAM = 0xFFFFF1D6;

    final List<Seat> seats = new ArrayList<>();
    String title = "", detail = "";
    boolean talking;
    Consumer<Boolean> onHold = b -> { };

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private Shader sky;
    private float glow;
    private boolean down;

    FireView(Context c) {
        super(c);
        text.setTextAlign(Paint.Align.CENTER);
        setClickable(true);
        setFocusable(true);
    }

    void show(String title, String detail) {
        boolean news = !title.equals(this.title);
        this.title = title;
        this.detail = detail;
        setContentDescription(title + ". " + detail);
        if (news) announceForAccessibility(title);
        invalidate();
    }

    private float fireX() {
        return getWidth() / 2f;
    }

    private float fireY() {
        return getHeight() * .70f;
    }

    private float unit() {
        return Math.min(getWidth(), getHeight() * .56f);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        sky = new LinearGradient(0, 0, 0, h * .56f, new int[]{0xFF17405A, 0xFF5B6B86, 0xFFD98C6B, 0xFFF4BE7E},
                new float[]{0, .5f, .85f, 1}, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), u = unit(), x = fireX(), y = fireY();
        boolean moving = ValueAnimator.areAnimatorsEnabled();
        float t = moving ? (System.nanoTime() / 1_000_000L % 1_000_000) / 1000f : 0;
        boolean live = talking;
        for (Seat s : seats) live |= s.speaking;
        glow += ((talking ? .35f + Voice.level * .65f : 0) - glow) * .25f;

        land(c, w, h, x, y, u);
        seats(c, x, y, u, t);
        logs(c, x, y, u);
        flame(c, x, y, u * (.215f + .05f * glow), u * (.40f + .20f * glow), 0xFFE4552B, t, 0);
        flame(c, x, y, u * (.155f + .04f * glow), u * (.29f + .16f * glow), 0xFFF99A2E, t * 1.3f, 2);
        flame(c, x, y, u * (.09f + .03f * glow), u * (.17f + .11f * glow), 0xFFFFE08A, t * 1.7f, 4);
        if (talking) sparks(c, x, y, u, t);
        words(c, w, h, u);

        if (live || glow > .01f) postInvalidateOnAnimation();
        else if (moving && isShown()) postInvalidateDelayed(70); // a calm fire needs few frames
    }

    private void land(Canvas c, float w, float h, float x, float y, float u) {
        p.setShader(sky);
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);
        float line = h * .47f;
        p.setColor(0xFF4A5468);
        path.rewind();
        path.moveTo(0, line - u * .02f);
        path.cubicTo(w * .22f, line - u * .24f, w * .36f, line - u * .02f, w * .55f, line - u * .09f);
        path.cubicTo(w * .75f, line - u * .2f, w * .88f, line - u * .1f, w, line - u * .06f);
        path.lineTo(w, h);
        path.lineTo(0, h);
        path.close();
        c.drawPath(path, p);
        p.setColor(0xFF2F4A45);
        c.drawOval(-w * .5f, line, w * 1.5f, line + h * 1.4f, p);
        for (int i = 12; i > 0; i--) { // firelight on the grass
            p.setColor((int) (5 + 7 * glow) << 24 | 0xFFB347);
            float r = u * (.05f * i + .06f * glow);
            c.drawOval(x - r * 1.15f, y - r * .62f, x + r * 1.15f, y + r * .62f, p);
        }
    }

    private void seats(Canvas c, float x, float y, float u, float t) {
        int n = seats.size();
        if (n == 0) return;
        float r = Math.min(.092f, .40f / n + .012f) * u;
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setTextSize(Math.max(r * .52f, 11 * getResources().getDisplayMetrics().density));
        for (int i = 0; i < n; i++) {
            Seat s = seats.get(i);
            double a = Math.PI * (n == 1 ? .5 : .02 + .96 * i / (n - 1.0));
            float sx = x - (float) Math.cos(a) * u * .385f, sy = y - u * .10f - (float) Math.sin(a) * u * .64f;
            if (s.speaking) {
                sy -= Math.abs((float) Math.sin(t * 7)) * r * .16f;
                p.setColor(0x40FFE08A);
                c.drawCircle(sx, sy, r * (1.45f + .5f * Voice.level), p);
            }
            Animal.draw(c, p, sx, sy, r, s.animal, s.awake, s.speaking ? Voice.level : 0);
            text.setColor(s.awake ? CREAM : 0xB3FFF1D6);
            c.drawText(cut(s.name, u * (n > 6 ? .19f : .27f)), sx, sy + r * 1.02f + text.getTextSize(), text);
        }
    }

    private void logs(Canvas c, float x, float y, float u) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(u * .058f);
        p.setColor(0xFF5A3A2A);
        c.drawLine(x - u * .17f, y + u * .055f, x + u * .15f, y - u * .01f, p);
        p.setColor(0xFF74492F);
        c.drawLine(x - u * .15f, y - u * .01f, x + u * .17f, y + u * .055f, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFD9A47A);
        c.drawCircle(x + u * .17f, y + u * .055f, u * .019f, p);
        c.drawCircle(x - u * .17f, y + u * .055f, u * .019f, p);
    }

    /** One tongue of fire: round below, a swaying tip above. */
    private void flame(Canvas c, float x, float y, float half, float tall, int color, float t, float shift) {
        float sway = (float) (Math.sin(t * 2.1 + shift) + .5 * Math.sin(t * 3.7 + shift)) * half * .22f;
        float top = y - tall * (1 + .04f * (float) Math.sin(t * 5 + shift));
        path.rewind();
        path.moveTo(x + sway, top);
        path.cubicTo(x + sway * .4f + half * .25f, y - tall * .62f, x + half * 1.08f, y - tall * .52f, x + half, y - half * .55f);
        path.cubicTo(x + half * .95f, y + half * .12f, x - half * .95f, y + half * .12f, x - half, y - half * .55f);
        path.cubicTo(x - half * 1.02f, y - tall * .42f, x - half * .5f, y - tall * .5f, x - half * .42f, y - tall * .7f);
        path.cubicTo(x - half * .2f, y - tall * .58f, x + sway - half * .15f, y - tall * .8f, x + sway, top);
        path.close();
        p.setColor(color);
        c.drawPath(path, p);
    }

    private void sparks(Canvas c, float x, float y, float u, float t) {
        for (int i = 0; i < 9; i++) {
            float life = (t * .7f + i * .37f) % 1;
            p.setColor((int) (255 * (1 - life)) << 24 | 0xFFD27A);
            c.drawCircle(x + (float) Math.sin(i * 2.4 + t) * u * .16f, y - u * (.25f + .6f * life), u * .008f, p);
        }
    }

    private void words(Canvas c, float w, float h, float u) {
        text.setColor(CREAM);
        text.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL));
        text.setTextSize(u * .082f);
        while (text.measureText(title) > w * .88f && text.getTextSize() > u * .04f) text.setTextSize(text.getTextSize() * .94f);
        c.drawText(cut(title, w * .92f), w / 2, h * .125f, text);
        text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        text.setTextSize(u * .042f);
        c.drawText(cut(detail, w * .9f), w / 2, h * .125f + u * .075f, text);
    }

    private String cut(String s, float room) {
        if (text.measureText(s) <= room) return s;
        int n = text.breakText(s, true, room - text.measureText("\u2026"), null);
        return s.substring(0, n) + "\u2026";
    }

    // ---------------------------------------------------------------- touch

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            float dx = e.getX() - fireX(), dy = e.getY() - (fireY() - unit() * .16f);
            if (Math.hypot(dx, dy) > unit() * .31f) return false;
            down = true;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            onHold.accept(true);
        } else if (down && (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL)) {
            down = false;
            onHold.accept(false);
        }
        return true;
    }

    /** With a screen reader or keyboard, one press starts talking and the next one stops. */
    @Override
    public boolean performClick() {
        onHold.accept(!talking);
        return true;
    }
}
