package app.lumbre;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.EditText;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** One deliberate copy outside the tribe. No track, times, recipients or conversation text. */
final class Waypoint {
    static final int SAVE = 9;
    private static final String GPX = "application/gpx+xml";
    private final MainActivity a;
    private String pending;

    Waypoint(MainActivity a) {
        this.a = a;
    }

    void choose(int[] goal, int[] end) {
        if (goal != null && end != null && (goal[0] != end[0] || goal[1] != end[1])) {
            String[] options = {title(R.string.pin_goal, goal), title(R.string.pin_end, end)};
            new AlertDialog.Builder(a).setTitle(R.string.garmin).setItems(options,
                    (d, i) -> confirm(options[i], i == 0 ? goal : end)).show();
        } else if (goal != null) confirm(title(R.string.pin_goal, goal), goal);
        else if (end != null) confirm(title(R.string.pin_end, end), end);
    }

    private String title(int label, int[] point) {
        return a.getString(label) + "\n" + String.format(Locale.ROOT, "%.6f, %.6f", point[0] / 1e6, point[1] / 1e6);
    }

    private void confirm(String title, int[] point) {
        if (point[0] < -90_000_000 || point[0] > 90_000_000 || point[1] < -180_000_000 || point[1] >= 180_000_000) {
            a.tell(R.string.waypoint_invalid);
            return;
        }
        String[] choices = {a.getString(R.string.point_connect), a.getString(R.string.point_maps), a.getString(R.string.point_gpx)};
        new AlertDialog.Builder(a).setTitle(title).setItems(choices, (d, i) -> {
            if (i == 2) file(title, point);
            else share(title, point, i == 0);
        }).setNegativeButton(android.R.string.cancel, null).show();
    }

    /** Android can tell us that an app opened. Only the watch can confirm the destination. */
    private void share(String title, int[] point, boolean connect) {
        String coordinates = String.format(Locale.ROOT, "%.6f,%.6f", point[0] / 1e6, point[1] / 1e6);
        Uri pin = Uri.parse("https://www.google.com/maps/search/").buildUpon()
                .appendQueryParameter("api", "1").appendQueryParameter("query", coordinates).build();
        Intent send = connect
                ? new Intent(Intent.ACTION_SEND).setPackage("com.garmin.android.apps.connectmobile")
                        .setType("text/plain").putExtra(Intent.EXTRA_TEXT, pin.toString())
                : new Intent(Intent.ACTION_VIEW, pin).setPackage("com.google.android.apps.maps");
        new AlertDialog.Builder(a).setTitle(title)
                .setMessage(connect ? R.string.point_connect_help : R.string.point_maps_help)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(connect ? R.string.point_send : R.string.point_open, (d, w) -> {
                    try {
                        a.startActivity(send);
                    } catch (ActivityNotFoundException | SecurityException e) {
                        new AlertDialog.Builder(a).setMessage(connect ? R.string.point_no_connect : R.string.point_no_maps)
                                .setPositiveButton(R.string.point_options, (dialog, which) -> confirm(title, point))
                                .setNegativeButton(android.R.string.cancel, null).show();
                    }
                }).show();
    }

    private void file(String title, int[] point) {
        EditText name = new EditText(a);
        name.setSingleLine();
        name.setHint(R.string.waypoint_name);
        name.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(32)});
        new AlertDialog.Builder(a).setTitle(title).setMessage(R.string.waypoint_help).setView(name)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.save, (d, w) -> {
                    pending = gpx(point, name.getText().toString());
                    try {
                        a.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                .setType(GPX).putExtra(Intent.EXTRA_TITLE, "Lumbre.gpx"), SAVE);
                    } catch (ActivityNotFoundException | SecurityException e) {
                        pending = null;
                        a.tell(R.string.waypoint_failed);
                    }
                }).show();
    }

    static String gpx(int[] point, String name) {
        String label = name.replaceAll("[^\\x20-\\x{D7FF}\\x{E000}-\\x{FFFD}\\x{10000}-\\x{10FFFF}]", "").trim();
        if (label.isEmpty()) label = "Lumbre";
        return String.format(Locale.ROOT, "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<gpx xmlns=\"http://www.topografix.com/GPX/1/1\" version=\"1.1\" creator=\"Lumbre\">"
                + "<wpt lat=\"%.6f\" lon=\"%.6f\"><name>%s</name></wpt></gpx>\n",
                point[0] / 1e6, point[1] / 1e6, android.text.TextUtils.htmlEncode(label));
    }

    void save(Bundle state) {
        if (pending != null) state.putString("waypoint", pending);
    }

    void restore(Bundle state) {
        pending = state.getString("waypoint");
    }

    void result(Uri file) {
        String copy = pending;
        pending = null;
        if (file == null || copy == null) return;
        if (!"content".equals(file.getScheme())) {
            a.tell(R.string.waypoint_failed);
            return;
        }
        a.away(() -> {
            try (OutputStream out = a.getContentResolver().openOutputStream(file, "wt")) {
                if (out == null) throw new IOException();
                out.write(copy.getBytes(StandardCharsets.UTF_8));
            } catch (IOException | RuntimeException e) {
                return () -> a.tell(R.string.waypoint_failed);
            }
            return () -> new AlertDialog.Builder(a).setMessage(R.string.waypoint_saved)
                    .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.open_explore, (d, w) -> {
                        try {
                            a.startActivity(new Intent(Intent.ACTION_VIEW).setPackage("com.garmin.android.apps.explore")
                                    .setDataAndType(file, GPX).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                        } catch (ActivityNotFoundException | SecurityException e) {
                            a.tell(R.string.waypoint_import);
                        }
                    }).show();
        });
    }
}
