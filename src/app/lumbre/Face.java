package app.lumbre;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;

/** One conversation in the row above the messages: a face, a name, and how much waits there. The fire is everybody. */
final class Face extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] animals; // nobody: the fire
    private final String name;
    private int count = -1;
    private boolean heard, live;
    private final float dp;

    Face(Context c, String name, int[] animals, boolean here, OnClickListener tap) {
        super(c);
        this.name = name;
        this.animals = animals;
        dp = getResources().getDisplayMetrics().density;
        text.setTextAlign(Paint.Align.CENTER);
        setSelected(here);
        setFocusable(true);
        setOnClickListener(tap);
        show(0);
    }

    void show(int n) {
        if (n == count) return;
        count = n;
        say();
    }

    /** A tribe: do we hear it, and is somebody speaking there? */
    void mark(boolean heard, boolean live) {
        if (heard == this.heard && live == this.live) return;
        this.heard = heard;
        this.live = live;
        say();
    }

    private void say() {
        setContentDescription(name + (count > 0 ? ". " + getContext().getString(R.string.unread_badge, count) : "")
                + (heard ? ". " + getContext().getString(R.string.listening) : "") + (live ? ". " + getContext().getString(R.string.talking) : ""));
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(Math.round(66 * dp), Math.round(88 * dp));
    }

    @Override
    protected void onDraw(Canvas c) {
        float x = getWidth() / 2f, y = 33 * dp, r = 27 * dp;
        p.setStyle(Paint.Style.FILL);
        p.setColor(isSelected() ? 0xFFFFD08A : 0x29FFF1D6);
        c.drawCircle(x, y, r, p);
        if (animals.length == 0) fire(c, x, y, r);
        else if (animals.length == 1) Animal.draw(c, p, x, y + r * .1f, r * .6f, animals[0], true, 0);
        else for (int i = 0; i < 2; i++) Animal.draw(c, p, x + (i * 2 - 1) * r * .4f, y + r * .1f, r * .36f, animals[i], true, 0);
        if (live) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(3 * dp);
            p.setColor(0xFFFF7A3D);
            c.drawCircle(x, y, r + 2 * dp, p);
            p.setStyle(Paint.Style.FILL);
        }
        if (heard) {
            p.setColor(FireView.CREAM);
            c.drawCircle(x - r * .75f, y + r * .75f, 9 * dp, p);
            p.setColor(0xFF3A3640);
            Symbol.draw(c, p, Symbol.EAR, x - r * .75f, y + r * .75f, 13 * dp);
            p.setStyle(Paint.Style.FILL);
        }
        if (count > 0) {
            String n = count > 99 ? "99+" : "" + count;
            text.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL));
            text.setTextSize(13 * dp);
            float half = Math.max(11 * dp, text.measureText(n) / 2 + 5 * dp), at = Math.min(x + r * .75f, getWidth() - half), up = 12 * dp;
            p.setColor(0xFFB3261E);
            c.drawCircle(at - half + 11 * dp, up, 11 * dp, p);
            c.drawCircle(at + half - 11 * dp, up, 11 * dp, p);
            c.drawRect(at - half + 11 * dp, up - 11 * dp, at + half - 11 * dp, up + 11 * dp, p);
            text.setColor(0xFFFFFFFF);
            c.drawText(n, at, up + 4.6f * dp, text);
        }
        text.setTypeface(Typeface.create(isSelected() ? "sans-serif-black" : "sans-serif-medium", Typeface.NORMAL));
        text.setTextSize(Math.min(14 * getResources().getConfiguration().fontScale, 18) * dp);
        text.setColor(isSelected() ? 0xFFFFD08A : FireView.CREAM);
        String s = name;
        float room = getWidth() - 2 * dp;
        while (text.measureText(s) > room && text.getTextSize() > 11 * dp) text.setTextSize(text.getTextSize() - dp / 2);
        if (text.measureText(s) > room) s = s.substring(0, text.breakText(s, true, room - text.measureText("\u2026"), null)) + "\u2026";
        c.drawText(s, x, 79 * dp, text);
    }

    private void fire(Canvas c, float x, float y, float r) {
        c.save();
        c.translate(x, y + r * .08f);
        c.scale(r * .62f, r * .62f);
        Path s = new Path();
        s.moveTo(.06f, -1);
        s.cubicTo(.14f, -.5f, .72f, -.3f, .72f, .24f);
        s.cubicTo(.72f, 1.05f, -.72f, 1.05f, -.72f, .24f);
        s.cubicTo(-.72f, -.05f, -.55f, -.25f, -.4f, -.45f);
        s.cubicTo(-.3f, -.28f, -.2f, -.2f, -.1f, -.2f);
        s.cubicTo(.04f, -.42f, -.06f, -.7f, .06f, -1);
        s.close();
        p.setColor(0xFFE4552B);
        c.drawPath(s, p);
        s.rewind();
        s.moveTo(0, -.12f);
        s.cubicTo(.08f, .12f, .36f, .2f, .36f, .46f);
        s.cubicTo(.36f, .92f, -.36f, .92f, -.36f, .46f);
        s.cubicTo(-.36f, .22f, -.06f, .16f, 0, -.12f);
        s.close();
        p.setColor(0xFFFFE08A);
        c.drawPath(s, p);
        c.restore();
    }
}
