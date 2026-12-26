package app.lumbre;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.FrameLayout;
import java.util.List;
import java.util.function.Consumer;

/** The valley where all our tribes have their fire. A little bigger, those where we talk more, if we want it counted. */
final class TribeMap extends FrameLayout {
    static final float MORE = .4f; // the biggest is this much bigger than the smallest

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path hills = new Path();
    private final ScaleGestureDetector fingers;
    private float[] weights = {};
    private boolean entered;

    TribeMap(Context c, Consumer<Integer> enter) {
        super(c);
        setWillNotDraw(false);
        fingers = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            private float all;

            @Override
            public boolean onScaleBegin(ScaleGestureDetector d) {
                all = 1;
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector d) {
                all *= d.getScaleFactor();
                if (all < 1.3f || entered) return true;
                int best = -1;
                double near = Double.MAX_VALUE;
                for (int i = 0; i < getChildCount(); i++) {
                    double far = Math.hypot(x(i) - d.getFocusX(), y(i) - d.getFocusY());
                    if (far < near) {
                        near = far;
                        best = i;
                    }
                }
                entered = best >= 0;
                if (entered) enter.accept(best);
                return true;
            }
        });
    }

    /** One face for each, and how much we talk there: from 0 to 1. */
    void show(List<Face> faces, float[] weights) {
        this.weights = weights;
        removeAllViews();
        for (Face f : faces) addView(f);
    }

    /** Spread the fingers over a tribe, and we are there. */
    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        fingers.onTouchEvent(e);
        return e.getPointerCount() > 1;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        fingers.onTouchEvent(e);
        return true;
    }

    /** From near to far, to one side and to the other: always the same place for the same one. */
    private float x(int i) {
        int rows = (getChildCount() + 1) / 2;
        boolean alone = getChildCount() % 2 == 1 && i == getChildCount() - 1;
        return getWidth() * (alone ? .5f : (i % 2 == 0 ? .3f : .7f) + (i / 2 % 2 == 0 ? -.04f : .04f) * Math.min(1, rows - 1));
    }

    private float y(int i) {
        int rows = (getChildCount() + 1) / 2;
        float top = getHeight() * .3f, bottom = getHeight() * .86f;
        return bottom - (bottom - top) * (i / 2 + .5f) / rows;
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (int i = 0; i < getChildCount(); i++) {
            android.view.View v = getChildAt(i);
            float size = 1 + MORE * (i < weights.length ? weights[i] : 0);
            v.setScaleX(size);
            v.setScaleY(size);
            int w = v.getMeasuredWidth(), h = v.getMeasuredHeight();
            v.layout(Math.round(x(i) - w / 2f), Math.round(y(i) - h / 2f), Math.round(x(i) + w / 2f), Math.round(y(i) + h / 2f));
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        p.setShader(new LinearGradient(0, 0, 0, h * .3f, 0xFF17405A, 0xFFD98C6B, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);
        int[] colors = {0xFF4A5468, 0xFF3A5454, 0xFF2F4A45};
        for (int n = 0; n < 3; n++) {
            float line = h * (.2f + .06f * n);
            hills.rewind();
            hills.moveTo(0, line);
            hills.cubicTo(w * (.2f + .1f * n), line - h * .09f, w * .4f, line + h * .03f, w * .6f, line - h * .04f);
            hills.cubicTo(w * .8f, line - h * .1f, w * .9f, line, w, line - h * .02f);
            hills.lineTo(w, h);
            hills.lineTo(0, h);
            hills.close();
            p.setColor(colors[n]);
            c.drawPath(hills, p);
        }
        for (int i = 0; i < getChildCount(); i++) for (int k = 5; k > 0; k--) { // the light of each fire on the grass
            p.setColor(0x0AFFB347);
            float r = getChildAt(i).getMeasuredWidth() * (.45f + .16f * k) * getChildAt(i).getScaleX();
            c.drawOval(x(i) - r, y(i) - r * .7f, x(i) + r, y(i) + r * .7f, p);
        }
    }
}
