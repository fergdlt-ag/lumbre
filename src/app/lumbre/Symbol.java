package app.lumbre;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

/** The small signs above each face: what waits for you from them, and how they can be reached. */
final class Symbol {
    static final int VOICE = 0, NOTE = 1, EAR = 2, BLUE = 3, WIFI = 4, NET = 5, HUNGRY = 6, STARVING = 7, ALL = 8; // the most useful first

    /** One sign, g wide and high, around x and y, in the colour that p has. */
    static void draw(Canvas c, Paint p, int kind, float x, float y, float g) {
        c.save();
        c.translate(x, y);
        c.scale(g, g);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(.1f);
        Path s = new Path();
        switch (kind) {
            case VOICE: // a loudspeaker
                s.moveTo(-.42f, -.13f);
                s.lineTo(-.22f, -.13f);
                s.lineTo(.02f, -.36f);
                s.lineTo(.02f, .36f);
                s.lineTo(-.22f, .13f);
                s.lineTo(-.42f, .13f);
                s.close();
                p.setStyle(Paint.Style.FILL);
                c.drawPath(s, p);
                p.setStyle(Paint.Style.STROKE);
                c.drawArc(-.12f, -.17f, .22f, .17f, -55, 110, false, p);
                c.drawArc(-.24f, -.34f, .42f, .34f, -55, 110, false, p);
                break;
            case NOTE: // an envelope
                s.moveTo(-.4f, -.27f);
                s.lineTo(.4f, -.27f);
                s.lineTo(.4f, .27f);
                s.lineTo(-.4f, .27f);
                s.close();
                s.moveTo(-.38f, -.24f);
                s.lineTo(0, .06f);
                s.lineTo(.38f, -.24f);
                c.drawPath(s, p);
                break;
            case EAR:
                s.moveTo(-.24f, -.1f);
                s.cubicTo(-.26f, -.54f, .32f, -.54f, .28f, -.08f);
                s.cubicTo(.26f, .12f, .06f, .14f, .06f, .3f);
                s.cubicTo(.04f, .5f, -.2f, .48f, -.2f, .28f);
                c.drawPath(s, p);
                s.rewind();
                s.moveTo(-.08f, -.08f);
                s.cubicTo(-.08f, -.3f, .13f, -.28f, .11f, -.09f);
                s.cubicTo(.1f, 0, -.02f, .02f, -.03f, .1f);
                c.drawPath(s, p);
                break;
            case BLUE: // the rune of Bluetooth
                s.moveTo(-.2f, -.2f);
                s.lineTo(.2f, .2f);
                s.lineTo(0, .42f);
                s.lineTo(0, -.42f);
                s.lineTo(.2f, -.2f);
                s.lineTo(-.2f, .2f);
                c.drawPath(s, p);
                break;
            case WIFI:
                c.drawArc(-.44f, -.3f, .44f, .58f, 225, 90, false, p);
                c.drawArc(-.25f, -.09f, .25f, .41f, 225, 90, false, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(0, .24f, .08f, p);
                break;
            case HUNGRY: // a bowl, with something left in it or with nothing
            case STARVING:
                s.moveTo(-.42f, -.06f);
                s.lineTo(.42f, -.06f);
                s.cubicTo(.38f, .46f, -.38f, .46f, -.42f, -.06f);
                s.close();
                if (kind == HUNGRY) {
                    c.drawPath(s, p);
                    c.clipPath(s);
                    p.setStyle(Paint.Style.FILL);
                    c.drawRect(-.5f, .13f, .5f, .5f, p);
                } else {
                    p.setColor(0xFFB3261E);
                    c.drawPath(s, p);
                    c.drawLine(0, -.44f, 0, -.32f, p); // how it rumbles
                    c.drawLine(-.24f, -.38f, -.2f, -.28f, p);
                    c.drawLine(.24f, -.38f, .2f, -.28f, p);
                }
                break;
            default: // the world
                p.setStrokeWidth(.08f);
                c.drawCircle(0, 0, .38f, p);
                c.drawOval(-.17f, -.38f, .17f, .38f, p);
                c.drawLine(-.38f, 0, .38f, 0, p);
        }
        p.setStyle(Paint.Style.FILL);
        c.restore();
    }
}
