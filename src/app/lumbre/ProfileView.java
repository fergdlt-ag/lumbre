package app.lumbre;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** The mountain seen from the side: how much is behind, and how much is still to climb. */
final class ProfileView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Plan plan;
    private int at = -1;

    ProfileView(Context c) {
        super(c);
    }

    void show(Plan p, int where) {
        plan = p;
        at = where;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (plan == null) return;
        float d = getResources().getDisplayMetrics().density, w = getWidth(), h = getHeight(), side = 9 * d;
        int low = Integer.MAX_VALUE, top = plan.high[plan.top()];
        for (short s : plan.high) low = Math.min(low, s);
        double span = Math.max(100, top - low), all = plan.far[Plan.COUNT - 1]; // a walk by the sea is not a wall
        float[] x = new float[Plan.COUNT], y = new float[Plan.COUNT];
        for (int n = 0; n < Plan.COUNT; n++) {
            x[n] = (float) (side + (w - 2 * side) * plan.far[n] / all);
            y[n] = (float) (h - 5 * d - (h - 17 * d) * (plan.high[n] - low) / span);
        }
        for (int part = 0; part < 2; part++) { // all of it, and over it what is done
            if (part == 1 && at < 1) break;
            int last = part == 0 ? Plan.COUNT - 1 : at;
            Path hill = new Path();
            hill.moveTo(x[0], h);
            for (int n = 0; n <= last; n++) hill.lineTo(x[n], y[n]);
            hill.lineTo(x[last], h);
            hill.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(part == 0 ? 0xFF47707C : 0xFFF99A2E);
            c.drawPath(hill, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        if (at >= 0) {
            paint.setColor(FireView.CREAM);
            c.drawCircle(x[at], y[at], 8 * d, paint);
            paint.setColor(0xFFD9442B);
            c.drawCircle(x[at], y[at], 5.5f * d, paint);
        }
        paint.setColor(FireView.CREAM);
        paint.setTextSize(10 * d);
        String peak = top + " m";
        float tx = Math.max(2 * d, Math.min(w - paint.measureText(peak) - 2 * d, x[plan.top()] - paint.measureText(peak) / 2));
        if (at < 0 || Math.abs(x[at] - x[plan.top()]) > 30 * d) c.drawText(peak, tx, 10 * d, paint);
    }
}
