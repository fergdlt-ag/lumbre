package app.lumbre;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** The way somebody has walked, with north up. No map under it yet: only its shape and its size. */
final class RouteView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Route route;

    RouteView(Context c, Route r) {
        super(c);
        route = r;
    }

    void show(Route r) {
        route = r;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density, w = getWidth(), h = getHeight();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF1F3D36);
        c.drawRoundRect(0, 0, w, h, 14 * d, 14 * d, paint);
        if (route.points.isEmpty()) return;
        double south = 90, north = -90, west = 180, east = -180;
        for (int[] p : route.points.values()) {
            south = Math.min(south, p[0] / 1e6);
            north = Math.max(north, p[0] / 1e6);
            west = Math.min(west, p[1] / 1e6);
            east = Math.max(east, p[1] / 1e6);
        }
        double metre = 111_320, thin = Math.max(.01, Math.cos(Math.toRadians((south + north) / 2))); // a degree, and one of longitude up here
        double tall = Math.max(200, (north - south) * metre), broad = Math.max(200, (east - west) * metre * thin);
        double scale = Math.min((h - 64 * d) / tall, (w - 48 * d) / broad), midLat = (south + north) / 2, midLon = (west + east) / 2; // pixels in a metre
        Path way = new Path();
        float x = 0, y = 0, firstX = 0, firstY = 0;
        for (int[] p : route.points.values()) {
            x = (float) (w / 2 + (p[1] / 1e6 - midLon) * metre * thin * scale);
            y = (float) (h / 2 - 8 * d - (p[0] / 1e6 - midLat) * metre * scale);
            if (way.isEmpty()) {
                way.moveTo(firstX = x, firstY = y);
                way.lineTo(x, y);
            } else way.lineTo(x, y);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(4 * d);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(0xFFF99A2E);
        c.drawPath(way, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(FireView.CREAM);
        c.drawCircle(firstX, firstY, 5 * d, paint);
        c.drawCircle(x, y, 10 * d, paint);
        paint.setColor(0xFFD9442B);
        c.drawCircle(x, y, 7 * d, paint);

        double[] round = {1, 2, 5};
        double bar = 1;
        for (double ten = 1; ten < 1e7; ten *= 10) for (double r : round) if (r * ten * scale <= w / 3) bar = r * ten;
        float long_ = (float) (bar * scale), left = 14 * d, low = h - 12 * d;
        paint.setColor(FireView.CREAM);
        paint.setStrokeWidth(2 * d);
        c.drawLine(left, low, left + long_, low, paint);
        paint.setTextSize(12 * d);
        c.drawText(bar >= 1000 ? Math.round(bar / 1000) + " km" : Math.round(bar) + " m", left, low - 5 * d, paint);
        c.drawText("N \u2191", w - 34 * d, low, paint);
    }
}
