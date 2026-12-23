package app.lumbre;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import java.util.function.Consumer;

/** The controls: a small loudspeaker to listen, a big red microphone to talk while held, and a small camera. */
final class RoundButton extends View {
    static final class Back extends View {
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);

        Back(Context c, OnClickListener tap) {
            super(c);
            setContentDescription(c.getString(R.string.navigate_back));
            setOnClickListener(tap);
            setFocusable(true);
        }

        @Override protected void onDraw(Canvas c) {
            float u = Math.min(getWidth(), getHeight()) / 48f;
            ink.setColor(0xFF17384A);
            c.drawCircle(24*u, 24*u, 21*u, ink);
            ink.setColor(FireView.CREAM);
            ink.setStrokeCap(Paint.Cap.ROUND);
            ink.setStrokeWidth(3*u);
            c.drawLine(13*u, 24*u, 35*u, 24*u, ink);
            c.drawLine(13*u, 24*u, 23*u, 14*u, ink);
            c.drawLine(13*u, 24*u, 23*u, 34*u, ink);
        }
    }

    static final class Badge extends View {
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int count = -1;
        String label;

        Badge(Context c) {
            super(c);
            ink.setTextAlign(Paint.Align.CENTER);
            ink.setFakeBoldText(true);
            show(0);
        }

        void show(int n) {
            if (n == count) return;
            count = n;
            label = n > 99 ? "99+" : Integer.toString(n);
            setVisibility(n > 0 ? VISIBLE : GONE);
            setContentDescription(getContext().getString(R.string.unread_badge, n));
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float x = getWidth()/2f, y = getHeight()/2f, r = Math.min(x, y);
            ink.setColor(0xFFFFD08A);
            c.drawCircle(x, y, r, ink);
            ink.setColor(0xFF2B2230);
            ink.setTextSize(r);
            ink.setTextSize(r * Math.min(1f, 1.55f*r / ink.measureText(label)));
            c.drawText(label, x, y - (ink.ascent() + ink.descent())/2, ink);
        }
    }

    boolean on;
    Consumer<Boolean> onChange = b -> { };

    static final int EARS = 0, TALK = 1, CAMERA = 2;

    private final int kind;
    private final boolean talk;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    RoundButton(Context c, int kind) {
        super(c);
        this.kind = kind;
        talk = kind == TALK;
        setClickable(true);
        setFocusable(true);
    }

    void show(boolean on, String says) {
        this.on = on;
        setContentDescription(says);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float x = getWidth() / 2f, y = getHeight() / 2f, r = Math.min(x, y) * .8f;
        p.setStyle(Paint.Style.FILL);
        if (talk && on) {
            p.setColor(0x55FF8A6B);
            c.drawCircle(x, y, r * (1.06f + .19f * Voice.level), p);
            postInvalidateOnAnimation();
        }
        p.setColor(talk ? on ? 0xFFFF4B38 : 0xFFD93025 : on ? 0xFFFFD08A : 0xFF35586A);
        c.drawCircle(x, y, r, p);
        c.save();
        c.translate(x, y);
        c.scale(r, r);
        p.setColor(talk || !on ? 0xFFFFF6E6 : 0xFF2B2230);
        p.setStrokeWidth(.09f);
        p.setStrokeCap(Paint.Cap.ROUND);
        Path s = new Path();
        if (talk) { // microphone
            c.drawCircle(0, -.3f, .17f, p);
            c.drawCircle(0, -.04f, .17f, p);
            c.drawRect(-.17f, -.3f, .17f, -.04f, p);
            p.setStyle(Paint.Style.STROKE);
            c.drawArc(-.32f, -.36f, .32f, .28f, 0, 180, false, p);
            c.drawLine(0, .28f, 0, .46f, p);
            c.drawLine(-.17f, .46f, .17f, .46f, p);
        } else if (kind == CAMERA) {
            c.drawRect(-.46f, -.24f, .46f, .34f, p);
            c.drawRect(-.18f, -.38f, .18f, -.2f, p);
            p.setColor(0xFF35586A);
            c.drawCircle(0, .05f, .2f, p);
        } else { // loudspeaker
            s.moveTo(-.48f, -.16f);
            s.lineTo(-.26f, -.16f);
            s.lineTo(.02f, -.42f);
            s.lineTo(.02f, .42f);
            s.lineTo(-.26f, .16f);
            s.lineTo(-.48f, .16f);
            s.close();
            c.drawPath(s, p);
            p.setStyle(Paint.Style.STROKE);
            if (on) {
                c.drawArc(-.18f, -.2f, .26f, .2f, -55, 110, false, p);
                c.drawArc(-.3f, -.38f, .5f, .38f, -55, 110, false, p);
            } else {
                c.drawLine(.2f, -.14f, .48f, .14f, p);
                c.drawLine(.48f, -.14f, .2f, .14f, p);
            }
        }
        c.restore();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            if (talk) onChange.accept(true);
        } else if (a == MotionEvent.ACTION_UP) {
            if (talk) onChange.accept(false);
            else performClick();
        } else if (a == MotionEvent.ACTION_CANCEL && talk) onChange.accept(false);
        return true;
    }

    /** With a screen reader or keyboard, one press starts and the next one stops. */
    @Override
    public boolean performClick() {
        onChange.accept(!on);
        return true;
    }
}
