package app.lumbre;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import java.util.function.Consumer;

/** The controls: an ear to listen, a big microphone to talk while held, and the small ones around them. */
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
            ink.setColor(0xFFB3261E);
            c.drawCircle(x, y, r, ink);
            ink.setColor(0xFFFFFFFF);
            ink.setTextSize(r);
            ink.setTextSize(r * Math.min(1f, 1.55f*r / ink.measureText(label)));
            c.drawText(label, x, y - (ink.ascent() + ink.descent())/2, ink);
        }
    }

    boolean on;
    Consumer<Boolean> onChange = b -> { };

    static final int EARS = 0, TALK = 1, CAMERA = 2, CHAT = 3, PLUS = 4, SEND = 5, MORE = 6;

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
        boolean warm = talk || kind == SEND;
        p.setColor(talk && on ? 0xFFFF4B38 : warm ? 0xFFF4793A : on ? 0xFFFFD08A : kind == CAMERA ? 0xFF35586A : 0xFF3F5F68);
        c.drawCircle(x, y, r, p);
        c.save();
        c.translate(x, y);
        c.scale(r, r);
        p.setColor(warm || on ? 0xFF2B2230 : 0xFFFFF6E6);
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
        } else if (kind == EARS) {
            Symbol.draw(c, p, Symbol.EAR, 0, 0, 1);
            p.setStrokeWidth(.1f);
            if (!on) c.drawLine(-.42f, .42f, .42f, -.42f, p);
        } else if (kind == MORE) {
            for (int i = -1; i < 2; i++) c.drawCircle(0, i * .36f, .1f, p);
        } else if (kind == PLUS) {
            c.drawLine(-.38f, 0, .38f, 0, p);
            c.drawLine(0, -.38f, 0, .38f, p);
        } else if (kind == SEND) {
            s.moveTo(-.4f, -.42f);
            s.lineTo(.52f, 0);
            s.lineTo(-.4f, .42f);
            s.lineTo(-.24f, 0);
            s.close();
            c.drawPath(s, p);
        } else { // what has been said
            p.setStyle(Paint.Style.STROKE);
            s.moveTo(-.42f, -.36f);
            s.lineTo(.42f, -.36f);
            s.lineTo(.42f, .24f);
            s.lineTo(-.1f, .24f);
            s.lineTo(-.36f, .46f);
            s.lineTo(-.36f, .24f);
            s.lineTo(-.42f, .24f);
            s.close();
            c.drawPath(s, p);
            c.drawLine(-.22f, -.15f, .22f, -.15f, p);
            c.drawLine(-.22f, .04f, .08f, .04f, p);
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
