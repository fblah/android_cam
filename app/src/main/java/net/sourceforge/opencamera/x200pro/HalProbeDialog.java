package net.sourceforge.opencamera.x200pro;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Displays the Vivo X200 Pro Camera2 HAL Capability Probe report in a scrollable dialog
 * with a one-tap "Copy JSON Report" button.
 */
public final class HalProbeDialog {
    private HalProbeDialog() {
    }

    public static void show(final Context context) {
        final HalCapabilityProbe.ProbeReport report = HalCapabilityProbe.runProbe(context);

        ScrollView scrollView = new ScrollView(context);
        int pad = (int) (16 * context.getResources().getDisplayMetrics().density);
        scrollView.setPadding(pad, pad, pad, pad);

        TextView textView = new TextView(context);
        textView.setTypeface(Typeface.MONOSPACE);
        textView.setTextSize(11f);
        textView.setTextIsSelectable(true);
        textView.setText(report.humanSummary + "--- JSON REPORT ---\n" + report.jsonReport);
        scrollView.addView(textView);

        new AlertDialog.Builder(context)
                .setTitle("X200 Pro HAL Probe")
                .setView(scrollView)
                .setPositiveButton("Copy JSON Report", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (clipboard != null) {
                            ClipData clip = ClipData.newPlainText("X200 Pro HAL Probe JSON", report.jsonReport);
                            clipboard.setPrimaryClip(clip);
                            Toast.makeText(context, "HAL Probe JSON copied to clipboard", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton(android.R.string.ok, null)
                .show();
    }
}
