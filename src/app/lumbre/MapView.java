package app.lumbre;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import java.util.ArrayList;
import java.util.List;

/** The map, with the way somebody has walked, where they go and where they end. In a bubble it stays still; as large as the screen it moves. */
final class MapView extends View {
    interface Tap {
        void at(int lat, int lon);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Tiles tiles;
    private final float d;
    private Route route = new Route(0, 0);
    int[] goal, end;                     // latitude and longitude, in millionths of a degree
    Tap tap;                             // null: only to look at
    List<Spot> spots = new ArrayList<>();
    List<Mate> mates = new ArrayList<>();
    boolean follow;                      // we stay in the middle, until a finger moves the map
    Runnable let = () -> { };            // and then somebody is told
    private int[] here;                  // us, now
    private float look = Float.NaN;

    /** Somebody else who is out there. */
    static final class Mate {
        String name;
        int animal;
        boolean awake;                   // heard of lately
        int[] at;
    }
    private double x = Globe.x(-3.7), y = Globe.y(40.2), zoom = Globe.LOW; // what is in the middle: all of Spain
    private boolean placed, still;
    private final ScaleGestureDetector pinch;
    private final GestureDetector finger;

    MapView(Context c, boolean still) {
        super(c);
        this.still = still;
        tiles = Tiles.of(c);
        d = getResources().getDisplayMetrics().density;
        if (java.util.Locale.getDefault().getCountry().equals("CH")) {
            x = Globe.x(8.2);
            y = Globe.y(46.8);
            zoom = 7;
        }
        pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector g) {
                zoom(g.getScaleFactor(), g.getFocusX(), g.getFocusY());
                return true;
            }
        });
        finger = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                follow = false;
                let.run();
                x += dx / world();
                y += dy / world();
                moved();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                zoom(2, e.getX(), e.getY());
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (tap != null) tap.at((int) Math.round(Globe.lat(y + (e.getY() - getHeight() / 2f) / world()) * 1e6),
                        (int) Math.round(Globe.lon(x + (e.getX() - getWidth() / 2f) / world()) * 1e6));
                return true;
            }
        });
    }

    /** The width of the whole world, in pixels. */
    private double world() {
        return 256 * d * Math.pow(2, zoom);
    }

    private void zoom(double by, float atX, float atY) {
        double before = world();
        zoom += Math.log(by) / Math.log(2);
        zoom = Math.max(3, Math.min(Globe.HIGH, zoom));
        double move = 1 / before - 1 / world(); // what is under the fingers stays there
        x += (atX - getWidth() / 2f) * move;
        y += (atY - getHeight() / 2f) * move;
        moved();
    }

    private void moved() {
        placed = true;
        x = Math.max(0, Math.min(1, x));
        y = Math.max(0, Math.min(1, y));
        invalidate();
    }

    /** We are here, and look that way. */
    void stand(int[] at, float way) {
        here = at;
        look = way;
        if (follow && at != null) {
            if (!placed || zoom < 13) zoom = 15.5;
            x = Globe.x(at[1] / 1e6);
            y = Globe.y(at[0] / 1e6);
            placed = true;
        }
        invalidate();
    }

    void show(Route r) {
        route = r;
        goal = r.goal;
        end = r.end;
        invalidate();
    }

    /** Everything again, as large as it fits. */
    void whole(Plan plan) {
        route.plan = plan;
        placed = false;
        invalidate();
    }

    /** The default country view says nothing about where the person is. */
    int[] searchCenter() {
        return !placed && route.plan == null && goal == null && end == null ? null
                : new int[]{(int) Math.round(Globe.lat(y) * 1e6), (int) Math.round(Globe.lon(x) * 1e6)};
    }

    void go(double lat, double lon, double zoom) {
        x = Globe.x(lon);
        y = Globe.y(lat);
        this.zoom = zoom;
        moved();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (still) return super.onTouchEvent(e);
        getParent().requestDisallowInterceptTouchEvent(true);
        pinch.onTouchEvent(e);
        finger.onTouchEvent(e);
        return true;
    }

    /** Everything there is, as large as it fits. */
    private void fit() {
        List<int[]> all = new ArrayList<>(route.points.values());
        if (route.plan != null) all.addAll(java.util.Arrays.asList(route.plan.points));
        if (goal != null) all.add(goal);
        if (end != null) all.add(end);
        if (all.isEmpty()) return;
        double west = 1, east = 0, north = 1, south = 0;
        for (int[] p : all) {
            west = Math.min(west, Globe.x(p[1] / 1e6));
            east = Math.max(east, Globe.x(p[1] / 1e6));
            north = Math.min(north, Globe.y(p[0] / 1e6));
            south = Math.max(south, Globe.y(p[0] / 1e6));
        }
        x = (west + east) / 2;
        y = (north + south) / 2;
        double wide = Math.max(1e-7, east - west), high = Math.max(1e-7, south - north);
        double world = Math.min(Math.max(40 * d, getWidth() - 48 * d) / wide, Math.max(40 * d, getHeight() - 64 * d) / high);
        zoom = Math.max(3, Math.min(15, Math.log(world / (256 * d)) / Math.log(2)));
    }

    private float left(int[] p) {
        return (float) (getWidth() / 2f + (Globe.x(p[1] / 1e6) - x) * world());
    }

    private float top(int[] p) {
        return (float) (getHeight() / 2f + (Globe.y(p[0] / 1e6) - y) * world());
    }

    @Override
    protected void onDraw(Canvas c) {
        if (getWidth() == 0 || getHeight() == 0) return;
        if (!placed) fit();
        float w = getWidth(), h = getHeight();
        Path edge = new Path();
        edge.addRoundRect(new RectF(0, 0, w, h), 14 * d, 14 * d, Path.Direction.CW);
        c.save();
        c.clipPath(edge);
        c.drawColor(0xFFDDE3D3);
        ground(c, w, h);

        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        if (route.plan != null) {
            Path plan = new Path();
            for (int[] p : route.plan.points) {
                if (plan.isEmpty()) plan.moveTo(left(p), top(p));
                else plan.lineTo(left(p), top(p));
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(0xFFFFFFFF);
            paint.setStrokeWidth(6 * d);
            c.drawPath(plan, paint);
            paint.setColor(0xFF2B5FC4);
            paint.setStrokeWidth(3 * d);
            c.drawPath(plan, paint);
        }

        Path way = new Path();
        int[] first = null, last = null;
        for (int[] p : route.points.values()) {
            if (first == null) way.moveTo(left(first = p), top(p));
            way.lineTo(left(p), top(p));
            last = p;
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(FireView.CREAM);
        paint.setStrokeWidth(7 * d);
        c.drawPath(way, paint);
        paint.setColor(0xFFE0561F);
        paint.setStrokeWidth(4 * d);
        c.drawPath(way, paint);
        paint.setStyle(Paint.Style.FILL);
        spots(c, w, h);
        if (first != null) dot(c, first, 0xFF17384A, 5);
        if (end != null) pin(c, end, 0xFF17384A, false);
        if (goal != null) pin(c, goal, 0xFFD9442B, true);
        if (last != null && here == null) dot(c, last, 0xFFF99A2E, 8);
        for (Mate m : mates) {
            float mx = left(m.at), my = top(m.at);
            paint.setColor(FireView.CREAM);
            c.drawCircle(mx, my, 19 * d, paint);
            Animal.draw(c, paint, mx, my + 1 * d, 12 * d, m.animal, m.awake, 0);
            name(c, m.name, mx, my + 32 * d);
        }
        if (here != null) us(c);

        double metre = Globe.metre(Globe.lat(y)) * world(), bar = 1;
        for (double ten = 1; ten < 1e7; ten *= 10) for (int r : new int[]{1, 2, 5}) if (r * ten * metre <= w / 4) bar = r * ten;
        paint.setTextSize(11 * d);
        label(c, bar >= 1000 ? Math.round(bar / 1000) + " km" : Math.round(bar) + " m", 10 * d, h - 14 * d);
        paint.setStrokeWidth(2 * d);
        c.drawLine(10 * d, h - 9 * d, (float) (10 * d + bar * metre), h - 9 * d, paint);
        String by = Globe.swiss(Globe.lat(y), Globe.lon(x)) ? "\u00a9 swisstopo" : "\u00a9 IGN, CC BY 4.0";
        paint.setTextSize(9 * d);
        label(c, by, w - paint.measureText(by) - 8 * d, h - 8 * d);
        c.restore();
    }

    private void ground(Canvas c, float w, float h) {
        int z = (int) Math.max(Globe.LOW, Math.min(Globe.HIGH, Math.floor(zoom + .8))), n = 1 << z;
        double side = world() / n, left = w / 2 - x * world(), top = h / 2 - y * world();
        int x0 = (int) Math.max(0, Math.floor(-left / side)), x1 = (int) Math.min(n - 1, Math.floor((w - left) / side));
        int y0 = (int) Math.max(0, Math.floor(-top / side)), y1 = (int) Math.min(n - 1, Math.floor((h - top) / side));
        if ((long) (x1 - x0 + 1) * (y1 - y0 + 1) > 200) return; // from too far away
        for (int i = x0; i <= x1; i++) for (int j = y0; j <= y1; j++) {
            RectF to = new RectF((float) (left + i * side), (float) (top + j * side), (float) (left + (i + 1) * side) + .5f, (float) (top + (j + 1) * side) + .5f);
            Bitmap b = tiles.get(Globe.tile(z, i, j), this);
            android.graphics.Rect part = null;
            for (int up = 1; b == null && up <= 5 && z - up >= Globe.LOW; up++) { // meanwhile, a piece of a wider one
                b = tiles.get(Globe.tile(z - up, i >> up, j >> up), null);
                if (b == null) continue;
                int s = Math.max(1, b.getWidth() >> up), a = (i & (1 << up) - 1) * s, e = (j & (1 << up) - 1) * s;
                part = new android.graphics.Rect(a, e, a + s, e + s);
            }
            if (b != null) c.drawBitmap(b, part, to, paint);
        }
    }

    /** What there is on the mountain. From far away only the peaks, and the names when we come closer. */
    private void spots(Canvas c, float w, float h) {
        if (still || zoom < 11.5) return;
        List<RectF> taken = new ArrayList<>();
        int drawn = 0;
        for (int kind : new int[]{Spot.HUT, Spot.WATER, Spot.PEAK, Spot.PASS}) for (Spot s : spots) { // the most useful first
            if (s.kind != kind || kind != Spot.PEAK && kind != Spot.HUT && zoom < 12.5) continue;
            float px = left(s.at()), py = top(s.at()), r = 10 * d;
            if (px < -r || py < -r || px > w + r || py > h + r) continue;
            RectF sign = new RectF(px - r, py - r, px + r, py + r);
            boolean free = true;
            for (RectF o : taken) free &= !RectF.intersects(o, sign);
            if (!free || drawn++ > 120) continue;
            taken.add(sign);
            sign(c, kind, px, py, r);
            if (zoom < 13.5) continue;
            paint.setTextSize(11 * d);
            float half = paint.measureText(s.name) / 2;
            RectF words = new RectF(px - half, py + r, px + half, py + r + 14 * d);
            for (RectF o : taken) free &= o == sign || !RectF.intersects(o, words);
            if (!free) continue;
            taken.add(words);
            name(c, s.name, px, py + r + 11 * d);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private void sign(Canvas c, int kind, float x, float y, float r) {
        int[] colours = {0xFF7A4B2A, 0xFF5A6470, 0xFFB3261E, 0xFF1F6FD0};
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(FireView.CREAM);
        c.drawCircle(x, y, r, paint);
        paint.setColor(colours[kind]);
        Path s = new Path();
        if (kind == Spot.PEAK) {
            s.moveTo(x - r * .68f, y + r * .45f);
            s.lineTo(x, y - r * .62f);
            s.lineTo(x + r * .68f, y + r * .45f);
        } else if (kind == Spot.HUT) {
            s.moveTo(x - r * .68f, y - r * .02f);
            s.lineTo(x, y - r * .66f);
            s.lineTo(x + r * .68f, y - r * .02f);
            c.drawRect(x - r * .44f, y - r * .04f, x + r * .44f, y + r * .5f, paint);
        } else if (kind == Spot.WATER) {
            s.moveTo(x, y - r * .72f);
            s.cubicTo(x + r * .3f, y - r * .2f, x + r * .5f, y, x + r * .5f, y + r * .2f);
            s.cubicTo(x + r * .5f, y + r * .8f, x - r * .5f, y + r * .8f, x - r * .5f, y + r * .2f);
            s.cubicTo(x - r * .5f, y, x - r * .3f, y - r * .2f, x, y - r * .72f);
        } else { // a pass: the low place between two high ones
            s.moveTo(x - r * .7f, y - r * .4f);
            s.quadTo(x, y + r * .5f, x + r * .7f, y - r * .4f);
            s.lineTo(x + r * .7f, y + r * .3f);
            s.lineTo(x - r * .7f, y + r * .3f);
        }
        s.close();
        c.drawPath(s, paint);
    }

    private void name(Canvas c, String s, float x, float low) {
        paint.setTextSize(11 * d);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3 * d);
        paint.setColor(FireView.CREAM);
        c.drawText(s, x, low, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF2B2230);
        c.drawText(s, x, low, paint);
        paint.setTextAlign(Paint.Align.LEFT);
    }

    /** An arrow, and what we have in front of us. */
    private void us(Canvas c) {
        float px = left(here), py = top(here), far = 110 * d;
        paint.setStyle(Paint.Style.FILL);
        if (Float.isNaN(look)) {
            dot(c, here, 0xFF1F6FD0, 9);
            return;
        }
        paint.setColor(0xFF000000);
        paint.setShader(new android.graphics.RadialGradient(px, py, far, 0x881F6FD0, 0x001F6FD0, android.graphics.Shader.TileMode.CLAMP));
        c.drawArc(px - far, py - far, px + far, py + far, look - 90 - 30, 60, true, paint);
        paint.setShader(null);
        c.save();
        c.rotate(look, px, py);
        for (int k = 0; k < 2; k++) {
            float r = (k == 0 ? 17 : 13) * d;
            paint.setColor(k == 0 ? FireView.CREAM : 0xFF1F6FD0);
            Path s = new Path();
            s.moveTo(px, py - r);
            s.lineTo(px + r * .75f, py + r * .8f);
            s.lineTo(px, py + r * .4f);
            s.lineTo(px - r * .75f, py + r * .8f);
            s.close();
            c.drawPath(s, paint);
        }
        c.restore();
    }

    private void dot(Canvas c, int[] p, int colour, float size) {
        paint.setColor(FireView.CREAM);
        c.drawCircle(left(p), top(p), (size + 3) * d, paint);
        paint.setColor(colour);
        c.drawCircle(left(p), top(p), size * d, paint);
    }

    /** A flag for where they go, a house for where they end. */
    private void pin(Canvas c, int[] p, int colour, boolean flag) {
        float px = left(p), py = top(p);
        paint.setColor(colour);
        Path drop = new Path();
        drop.moveTo(px, py);
        drop.lineTo(px - 9 * d, py - 16 * d);
        drop.lineTo(px + 9 * d, py - 16 * d);
        drop.close();
        c.drawPath(drop, paint);
        c.drawCircle(px, py - 22 * d, 13 * d, paint);
        paint.setColor(FireView.CREAM);
        Path s = new Path();
        if (flag) {
            c.drawRect(px - 5 * d, py - 29 * d, px - 3.4f * d, py - 14 * d, paint);
            s.moveTo(px - 3.4f * d, py - 29 * d);
            s.lineTo(px + 7 * d, py - 25 * d);
            s.lineTo(px - 3.4f * d, py - 21 * d);
        } else {
            s.moveTo(px - 8 * d, py - 22 * d);
            s.lineTo(px, py - 30 * d);
            s.lineTo(px + 8 * d, py - 22 * d);
            c.drawRect(px - 5 * d, py - 22 * d, px + 5 * d, py - 15 * d, paint);
        }
        s.close();
        c.drawPath(s, paint);
    }

    private void label(Canvas c, String text, float at, float low) {
        paint.setColor(0xCCFFF1D6);
        c.drawRect(at - 3 * d, low - paint.getTextSize(), at + paint.measureText(text) + 3 * d, low + 3 * d, paint);
        paint.setColor(0xFF2B2230);
        c.drawText(text, at, low, paint);
    }
}
