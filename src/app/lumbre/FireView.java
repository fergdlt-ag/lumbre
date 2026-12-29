package app.lumbre;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** The family around a fire. Embers while the radio rests, flames while it listens, a blaze with your voice. */
final class FireView extends View {
    static final class Seat {
        long id;
        String name;
        int animal;
        final int[] signs = new int[Symbol.ALL]; // 0 is not shown; the first two are numbers
        String says = "";                        // the same for whoever cannot see them
        int size = Bond.MEDIUM;                  // how much their animal has grown
        boolean awake, speaking, chosen, unproven;
    }

    static final int CREAM = 0xFFFFF1D6;
    private static final float[] GROWN = {.78f, 1, 1.2f};

    final List<Seat> seats = new ArrayList<>();
    String title = "", detail = "";
    boolean talking, listening;
    int head;                              // and by the tribes above
    int foot;                              // room taken by the controls below, in pixels
    Consumer<Long> onPick = id -> { };     // somebody was tapped
    Consumer<Long> onHold = id -> { };     // or held
    Runnable onPinch;                      // two fingers together: from further away
    private android.view.ScaleGestureDetector fingers;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private Shader sky;
    private float glow, heat;

    FireView(Context c) {
        super(c);
        text.setTextAlign(Paint.Align.CENTER);
    }

    void show(String title, String detail) {
        boolean news = !title.equals(this.title);
        this.title = title;
        this.detail = detail;
        StringBuilder all = new StringBuilder(title + ". " + detail);
        for (Seat s : seats) if (!s.says.isEmpty()) all.append(". ").append(s.says);
        setContentDescription(all);
        if (news) announceForAccessibility(title);
        invalidate();
    }

    private float fireX() {
        return getWidth() / 2f;
    }

    private float fireY() {
        return getHeight() - foot - unit() * .12f;
    }

    private float unit() {
        return Math.max(1f, Math.min(getWidth(), (getHeight() - foot - head) * .74f));
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        sky();
    }

    /** The invite button, missing messages and navigation bar all change the available space. */
    void controls(int height) {
        if (foot == height) return;
        foot = height;
        sky();
        invalidate();
    }

    private void sky() {
        float line = fireY() - unit() * .5f;
        sky = new LinearGradient(0, 0, 0, line * 1.16f, new int[]{0xFF17405A, 0xFF5B6B86, 0xFFD98C6B, 0xFFF4BE7E},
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
        heat += ((listening || talking ? 1 : 0) - heat) * (moving ? .12f : 1);
        float big = .42f + .58f * heat; // embers or flames

        land(c, w, h, x, y, u);
        seats(c, x, y, u, t);
        logs(c, x, y, u);
        flame(c, x, y, u * (.215f + .05f * glow) * big, u * (.40f + .20f * glow) * big, 0xFFE4552B, t, 0);
        flame(c, x, y, u * (.155f + .04f * glow) * big, u * (.29f + .16f * glow) * big, 0xFFF99A2E, t * 1.3f, 2);
        flame(c, x, y, u * (.09f + .03f * glow) * big, u * (.17f + .11f * glow) * big, 0xFFFFE08A, t * 1.7f, 4);
        if (talking) sparks(c, x, y, u, t);
        words(c, w, h, u);

        if (live || glow > .01f || Math.abs(heat - (listening ? 1 : 0)) > .01f) postInvalidateOnAnimation();
        else if (moving && isShown()) postInvalidateDelayed(listening ? 80 : 160); // a calm fire needs few frames
    }

    private void land(Canvas c, float w, float h, float x, float y, float u) {
        p.setShader(sky);
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);
        float line = y - u * .5f;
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
            p.setColor((int) (2 + 3 * heat + 7 * glow) << 24 | 0xFFB347);
            float r = u * (.05f * i + .06f * glow);
            c.drawOval(x - r * 1.15f, y - r * .62f, x + r * 1.15f, y + r * .62f, p);
        }
    }

    private static float size(int n) {
        return Math.min(.092f, .40f / n + .012f);
    }

    private static double angle(int i, int n) {
        return Math.PI * (n == 1 ? .5 : .02 + .96 * i / (n - 1.0));
    }

    private float seatX(int i, int n) {
        return fireX() - (float) Math.cos(angle(i, n)) * unit() * .385f;
    }

    private float seatY(int i, int n) {
        return fireY() - unit() * .10f - (float) Math.sin(angle(i, n)) * unit() * .58f;
    }

    private void seats(Canvas c, float x, float y, float u, float t) {
        int n = seats.size();
        if (n == 0) return;
        float all = size(n) * u;
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setTextSize(Math.max(all * .52f, 11 * getResources().getDisplayMetrics().density));
        for (int i = 0; i < n; i++) {
            Seat s = seats.get(i);
            float sx = seatX(i, n), sy = seatY(i, n), r = all * GROWN[s.size];
            if (s.speaking) {
                sy -= Math.abs((float) Math.sin(t * 7)) * r * .16f;
                p.setColor(0x40FFE08A);
                c.drawCircle(sx, sy, r * (1.45f + .5f * Voice.level), p);
            }
            if (s.chosen) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(r * .13f);
                p.setColor(0xFFFFE08A);
                c.drawCircle(sx, sy, r * 1.2f, p);
                p.setStyle(Paint.Style.FILL);
            }
            Animal.draw(c, p, sx, sy, r, s.animal, s.awake, s.speaking ? Voice.level : 0);
            if (s.unproven) { // an admin says that this is them, and we have not said so
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(r * .11f);
                p.setColor(0xFFFFD08A);
                p.setPathEffect(new android.graphics.DashPathEffect(new float[]{r * .3f, r * .24f}, 0));
                c.drawCircle(sx, sy, r * 1.24f, p);
                p.setPathEffect(null);
                p.setStyle(Paint.Style.FILL);
            }
            text.setColor(s.awake ? CREAM : 0xB3FFF1D6);
            c.drawText(cut(s.name, u * (n > 6 ? .19f : .27f)), sx, sy + Math.max(r, all) * (s.unproven ? 1.24f : 1.02f) + text.getTextSize(), text);
        }
        float size = text.getTextSize();
        for (int i = 0; i < n; i++) signs(c, seats.get(i), seatX(i, n), seatY(i, n) - all * 1.5f * Math.max(1, GROWN[seats.get(i).size]), all, n);
        text.setTextSize(size);
    }

    /** A row of small signs above a head. When there are many of us only the most useful ones fit. */
    private void signs(Canvas c, Seat s, float x, float y, float r, int people) {
        int most = people <= 5 ? Symbol.ALL : people <= 7 ? 3 : 2;
        if (people > 7 && s.signs[Symbol.VOICE] > 0 && s.signs[Symbol.NOTE] > 0) { // room for one number only
            s.signs[Symbol.NOTE] += s.signs[Symbol.VOICE];
            s.signs[Symbol.VOICE] = 0;
        }
        float g = Math.max(r * .48f, 12 * getResources().getDisplayMetrics().density), wide = 0;
        text.setTextSize(g * .86f);
        int shown = 0;
        for (int k = 0; k < Symbol.ALL; k++) if (s.signs[k] > 0 && shown++ < most) wide += room(s, k, g);
        if (shown == 0) return;
        float edge = g * .3f, half = wide / 2 + edge, tall = g * .68f;
        x = Math.max(half + 4, Math.min(getWidth() - half - 4, x));
        p.setColor(CREAM);
        c.drawRect(x - half + tall, y - tall, x + half - tall, y + tall, p);
        c.drawCircle(x - half + tall, y, tall, p);
        c.drawCircle(x + half - tall, y, tall, p);
        float at = x - wide / 2;
        shown = 0;
        for (int k = 0; k < Symbol.ALL; k++) if (s.signs[k] > 0 && shown++ < most) {
            boolean news = k <= Symbol.NOTE;
            p.setColor(news ? 0xFFB3261E : 0xFF3A3640);
            Symbol.draw(c, p, k, at + g * .55f, y, g);
            if (news) {
                text.setColor(0xFFB3261E);
                c.drawText(number(s.signs[k]), at + g * 1.08f + text.measureText(number(s.signs[k])) / 2, y + g * .31f, text);
            }
            at += room(s, k, g);
        }
    }

    private static String number(int n) {
        return n > 99 ? "99+" : "" + n;
    }

    private float room(Seat s, int k, float g) {
        return g * 1.1f + (k <= Symbol.NOTE ? text.measureText(number(s.signs[k])) + g * .12f : 0);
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
        float room = w - 124 * getResources().getDisplayMetrics().density; // the button in the corner needs its place
        while (text.measureText(title) > room && text.getTextSize() > u * .04f) text.setTextSize(text.getTextSize() * .94f);
        float line = head == 0 ? h * .125f : head + u * .09f;
        c.drawText(cut(title, room), w / 2, line, text);
        text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        text.setTextSize(u * .042f);
        c.drawText(cut(detail, w * .9f), w / 2, line + u * .08f, text);
    }

    private String cut(String s, float room) {
        if (text.measureText(s) <= room) return s;
        int n = text.breakText(s, true, room - text.measureText("\u2026"), null);
        return s.substring(0, n) + "\u2026";
    }

    // ---------------------------------------------------------------- touch

    private Runnable holding;

    /** Tap a face to open its conversation, hold it to choose several. */
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (onPinch != null) {
            if (fingers == null) fingers = new android.view.ScaleGestureDetector(getContext(), new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                private float all;

                @Override
                public boolean onScaleBegin(android.view.ScaleGestureDetector d) {
                    all = 1;
                    return true;
                }

                @Override
                public boolean onScale(android.view.ScaleGestureDetector d) {
                    float before = all;
                    all *= d.getScaleFactor();
                    if (before > .75f && all <= .75f) post(onPinch);
                    return true;
                }
            });
            fingers.onTouchEvent(e);
            if (e.getPointerCount() > 1) {
                letGo();
                return true;
            }
        }
        int n = seats.size();
        for (int i = 0; i < n; i++) {
            if (Math.hypot(e.getX() - seatX(i, n), e.getY() - seatY(i, n)) > (size(n) + .05f) * unit()) continue;
            long id = seats.get(i).id;
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                holding = () -> {
                    holding = null;
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                    onHold.accept(id);
                };
                postDelayed(holding, android.view.ViewConfiguration.getLongPressTimeout());
            } else if (a == MotionEvent.ACTION_CANCEL) letGo();
            else if (a == MotionEvent.ACTION_UP && letGo()) onPick.accept(id);
            return true;
        }
        letGo();
        return true;
    }

    /** True if the finger was not there long enough to be holding. */
    private boolean letGo() {
        boolean was = holding != null;
        if (was) removeCallbacks(holding);
        holding = null;
        return was;
    }
}
