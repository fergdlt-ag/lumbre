package app.lumbre;

import android.graphics.Canvas;
import android.graphics.Paint;

/** Eight little faces, drawn with circles and curves. Asleep when away, mouth moving with the voice. */
final class Animal {
    static final int COUNT = 8;
    private static final int DARK = 0xFF2B2230, WHITE = 0xFFFFF6E6;

    //                                   fox         bear        rabbit      owl         cat         frog        panda       pig
    private static final int[] FUR = {0xFFE8743B, 0xFF9A6240, 0xFFD9CFC6, 0xFF8C7A9E, 0xFFF0B24A, 0xFF7DB65C, 0xFFFFF6E6, 0xFFF2A3A0};
    private static final int[] INNER = {0xFF2B2230, 0xFFD9A47A, 0xFFF2A3A0, 0xFF6B5B7D, 0xFFF7D9A0, 0xFF7DB65C, 0xFF2B2230, 0xFFDB7F80};
    private static final int[] FACE = {0xFFFFF6E6, 0xFFD9A47A, 0xFFFFF6E6, 0xFFFFE9C2, 0xFFFFE9C2, 0xFFBFDE9A, 0xFFFFF6E6, 0xFFE8888A};

    /** @param mouth 0 closed to 1 wide open */
    static void draw(Canvas c, Paint p, float x, float y, float r, int kind, boolean awake, float mouth) {
        kind = Math.floorMod(kind, COUNT);
        c.save();
        c.translate(x, y);
        c.scale(r, r); // from here on, the head is a circle of radius 1
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        for (int s = -1; s < 2; s += 2) ear(c, p, kind, s);
        p.setColor(FUR[kind]);
        c.drawOval(-1, -.88f, 1, .92f, p);
        p.setColor(FACE[kind]);
        if (kind == 0) for (int s = -1; s < 2; s += 2) c.drawOval(s * .5f - .44f, .02f, s * .5f + .44f, .82f, p);
        if (kind == 1 || kind == 2 || kind == 4 || kind == 6) c.drawOval(-.42f, .1f, .42f, .74f, p);
        if (kind == 5) c.drawOval(-.8f, .1f, .8f, .86f, p);
        if (kind == 7) c.drawOval(-.38f, .06f, .38f, .56f, p);
        for (int s = -1; s < 2; s += 2) eye(c, p, kind, s, awake);
        nose(c, p, kind);
        if (kind != 3) {
            float open = .05f + .24f * mouth, top = kind == 7 ? .66f : .48f, wide = kind == 5 ? .42f : .15f;
            p.setColor(kind == 7 || kind == 5 || kind == 0 ? DARK : 0xFF7A3540);
            c.drawOval(-wide - .06f * mouth, top, wide + .06f * mouth, top + open, p);
        }
        c.restore();
    }

    private static void ear(Canvas c, Paint p, int kind, int s) {
        c.save();
        c.scale(s, 1);
        p.setColor(kind == 6 ? DARK : FUR[kind]);
        if (kind == 2) {
            c.rotate(10);
            c.drawOval(.12f, -2.05f, .66f, -.4f, p);
            p.setColor(INNER[kind]);
            c.drawOval(.26f, -1.85f, .52f, -.7f, p);
        } else if (kind == 1 || kind == 6) {
            c.drawCircle(.72f, -.7f, .36f, p);
            p.setColor(INNER[kind]);
            c.drawCircle(.72f, -.7f, .19f, p);
        } else if (kind == 5) {
            c.drawCircle(.5f, -.74f, .4f, p);
        } else { // pointed: fox, owl, cat, pig
            float tip = kind == 0 ? -1.4f : kind == 4 ? -1.28f : -1.12f;
            peak(c, p, .1f, -.8f, .8f, tip, .98f, -.25f);
            p.setColor(INNER[kind]);
            peak(c, p, .36f, -.76f, .76f, tip + .22f, .86f, -.45f);
        }
        c.restore();
    }

    private static void peak(Canvas c, Paint p, float x1, float y1, float x2, float y2, float x3, float y3) {
        android.graphics.Path t = new android.graphics.Path();
        t.moveTo(x1, y1);
        t.quadTo(x1 + (x2 - x1) * .45f, y2 + .12f, x2, y2);
        t.quadTo(x3 + .04f, y2 + .35f, x3, y3);
        t.close();
        c.drawPath(t, p);
    }

    private static void eye(Canvas c, Paint p, int kind, int s, boolean awake) {
        float x = s * (kind == 5 ? .5f : kind == 3 ? .4f : .42f), y = kind == 5 ? -.74f : kind == 3 ? -.12f : -.08f;
        if (kind == 6) {
            p.setColor(DARK);
            c.drawOval(x - .27f, y - .22f, x + .27f, y + .32f, p);
        }
        if (kind == 3 || kind == 5) {
            p.setColor(awake ? WHITE : FACE[kind]);
            c.drawCircle(x, y, kind == 3 ? .36f : .27f, p);
        }
        boolean pale = kind == 6;
        p.setColor(pale ? WHITE : DARK);
        if (awake) {
            float big = kind == 3 ? .18f : .125f;
            c.drawCircle(x, y, big, p);
            p.setColor(pale ? DARK : WHITE);
            c.drawCircle(x + .04f, y - .04f, big * .35f, p);
        } else { // a closed lid
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(.07f);
            c.drawArc(x - .16f, y - .14f, x + .16f, y + .12f, 20, 140, false, p);
            p.setStyle(Paint.Style.FILL);
        }
    }

    private static void nose(Canvas c, Paint p, int kind) {
        if (kind == 3) {
            p.setColor(0xFFF2A53B);
            peak(c, p, -.13f, .06f, 0, .5f, .13f, .06f);
        } else if (kind == 7) {
            p.setColor(0xFFA84E55);
            c.drawOval(-.2f, .2f, -.06f, .42f, p);
            c.drawOval(.06f, .2f, .2f, .42f, p);
        } else if (kind == 5) {
            p.setColor(0xFF4F7D38);
            c.drawCircle(-.1f, .1f, .035f, p);
            c.drawCircle(.1f, .1f, .035f, p);
        } else {
            p.setColor(kind == 2 || kind == 4 ? 0xFFD9707A : DARK);
            c.drawOval(-.13f, .2f, .13f, .39f, p);
        }
    }
}
