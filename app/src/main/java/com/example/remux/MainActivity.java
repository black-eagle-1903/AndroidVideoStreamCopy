package com.example.remux;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.Cursor;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private static final int REQ_OPEN = 1;
    private static final int REQ_SAVE = 2;
    private static final String CHANNEL_ID = "done";

    private Uri input;
    private final List<CheckBox> boxes = new ArrayList<>();
    private LinearLayout trackList;
    private TextView status;
    private ProgressBar progress;
    private Button pickBtn, saveBtn, openBtn;
    private Uri lastOut;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        pickBtn = new Button(this);
        pickBtn.setText(R.string.pick_video);
        pickBtn.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("video/*");
            startActivityForResult(i, REQ_OPEN);
        });

        status = new TextView(this);
        status.setText(R.string.select_prompt);
        status.setPadding(0, pad, 0, pad / 2);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        progress.setVisibility(View.GONE);

        trackList = new LinearLayout(this);
        trackList.setOrientation(LinearLayout.VERTICAL);

        saveBtn = new Button(this);
        saveBtn.setText(R.string.save_btn);
        saveBtn.setEnabled(false);
        saveBtn.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("video/mp4");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            i.putExtra(Intent.EXTRA_TITLE, suggestedName());
            // Ask the system file picker to start in the source file's folder.
            i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, input);
            startActivityForResult(i, REQ_SAVE);
        });

        openBtn = new Button(this);
        openBtn.setText(R.string.open_btn);
        openBtn.setVisibility(View.GONE);
        openBtn.setOnClickListener(v -> openLast());

        root.addView(pickBtn);
        root.addView(status);
        root.addView(progress);
        root.addView(trackList);
        root.addView(saveBtn);
        root.addView(openBtn);

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        if (req == REQ_OPEN) {
            input = data.getData();
            loadTracks();
        } else if (req == REQ_SAVE) {
            Uri out = data.getData();
            try {
                // Keep access so the notification / open button can launch the file later.
                getContentResolver().takePersistableUriPermission(out,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            startRemux(out);
        }
    }

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(
                uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null) return n;
            }
        } catch (Exception ignored) {
        }
        return "video.mp4";
    }

    private Intent viewIntent(Uri uri) {
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, "video/mp4");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return i;
    }

    private void openLast() {
        if (lastOut == null) return;
        try {
            startActivity(viewIntent(lastOut));
        } catch (ActivityNotFoundException e) {
            status.setText(R.string.no_player);
        }
    }

    private void notifyDone(Uri out) {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL_ID,
                    getString(R.string.channel_name), NotificationManager.IMPORTANCE_DEFAULT));
            Intent view = viewIntent(out);
            view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(this, 0, view,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = new Notification.Builder(this, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_done)
                    .setContentTitle(getString(R.string.notif_title))
                    .setContentText(displayName(out))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            nm.notify(1, n);
        } catch (Exception ignored) {
            // Notifications are a convenience; never fail the job because of them.
        }
    }

    private long querySize(Uri uri) {
        try (Cursor c = getContentResolver().query(
                uri, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getLong(0);
        } catch (Exception ignored) {
        }
        return 0;
    }

    private String suggestedName() {
        String n = displayName(input);
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        return n + "_copy.mp4";
    }

    private void loadTracks() {
        trackList.removeAllViews();
        boxes.clear();
        openBtn.setVisibility(View.GONE);
        saveBtn.setEnabled(false);
        progress.setVisibility(View.GONE);
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(this, input, null);
            boolean haveV = false, haveA = false;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                String label = "#" + i + "  " + mime;
                boolean check = false;
                if (mime.startsWith("video/")) {
                    if (f.containsKey(MediaFormat.KEY_WIDTH)) {
                        label += "  " + f.getInteger(MediaFormat.KEY_WIDTH) + "x"
                                + f.getInteger(MediaFormat.KEY_HEIGHT);
                    }
                    if (!haveV) { check = true; haveV = true; }
                } else if (mime.startsWith("audio/")) {
                    if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        label += "  " + f.getInteger(MediaFormat.KEY_SAMPLE_RATE) + " Hz";
                    }
                    if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        label += "  " + f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) + " ch";
                    }
                    if (!haveA) { check = true; haveA = true; }
                }
                CheckBox cb = new CheckBox(this);
                cb.setText(label);
                cb.setChecked(check);
                boxes.add(cb);
                trackList.addView(cb);
            }
            status.setText(getString(R.string.streams_found, ex.getTrackCount()));
            saveBtn.setEnabled(ex.getTrackCount() > 0);
        } catch (Exception e) {
            status.setText(getString(R.string.read_error, String.valueOf(e)));
        } finally {
            ex.release();
        }
    }

    private void setBusy(boolean busy) {
        pickBtn.setEnabled(!busy);
        saveBtn.setEnabled(!busy);
        if (busy) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void startRemux(final Uri out) {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 100);
        }
        openBtn.setVisibility(View.GONE);
        final boolean[] selected = new boolean[boxes.size()];
        for (int i = 0; i < selected.length; i++) selected[i] = boxes.get(i).isChecked();

        setBusy(true);
        progress.setIndeterminate(false);
        progress.setProgress(0);
        progress.setVisibility(View.VISIBLE);
        status.setText(R.string.working_plain);

        new Thread(() -> {
            String msg;
            boolean success = false;
            try {
                remux(out, selected);
                msg = getString(R.string.done);
                success = true;
            } catch (Exception e) {
                // Remove the incomplete output file.
                try {
                    DocumentsContract.deleteDocument(getContentResolver(), out);
                } catch (Exception ignored) {
                }
                msg = getString(R.string.error, String.valueOf(e.getMessage() != null
                        ? e.getMessage() : e));
            }
            final String m = msg;
            final boolean ok = success;
            runOnUiThread(() -> {
                status.setText(m);
                progress.setVisibility(View.GONE);
                setBusy(false);
                if (ok) {
                    lastOut = out;
                    openBtn.setVisibility(View.VISIBLE);
                    notifyDone(out);
                }
            });
        }).start();
    }

    private void remux(Uri out, boolean[] selected) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer mux = null;
        ParcelFileDescriptor pfd = null;
        boolean started = false;
        boolean ok = false;
        try {
            ex.setDataSource(this, input, null);
            // The muxer needs a read/write, seekable descriptor.
            pfd = getContentResolver().openFileDescriptor(out, "rw");
            if (pfd == null) throw new IOException("Cannot open output file");
            mux = new MediaMuxer(pfd.getFileDescriptor(),
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

            int n = ex.getTrackCount();
            int[] map = new int[n];
            int count = 0;
            long durationUs = 0;
            for (int i = 0; i < n; i++) {
                map[i] = -1;
                if (i >= selected.length || !selected[i]) continue;
                MediaFormat f = ex.getTrackFormat(i);
                ex.selectTrack(i);
                map[i] = mux.addTrack(f);
                count++;
                if (f.containsKey(MediaFormat.KEY_DURATION)) {
                    durationUs = Math.max(durationUs, f.getLong(MediaFormat.KEY_DURATION));
                }
                if (f.containsKey("rotation-degrees")) {
                    mux.setOrientationHint(f.getInteger("rotation-degrees"));
                }
            }
            if (count == 0) throw new Exception(getString(R.string.none_selected));

            mux.start();
            started = true;

            ByteBuffer buf = ByteBuffer.allocate(4 * 1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long lastUi = 0;
            long totalBytes = querySize(input);
            long bytesRead = 0;
            boolean indeterminateSet = false;
            while (true) {
                buf.clear();
                int size = ex.readSampleData(buf, 0);
                if (size < 0) break;
                bytesRead += size;
                info.offset = 0;
                info.size = size;
                info.presentationTimeUs = ex.getSampleTime();
                info.flags = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                        ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                int t = map[ex.getSampleTrackIndex()];
                if (t >= 0) mux.writeSampleData(t, buf, info);

                long now = System.nanoTime();
                if (now - lastUi > 200_000_000L) {
                    lastUi = now;
                    int p = -1;
                    if (durationUs > 0) {
                        // Normal case: position in the video vs. its duration.
                        p = (int) Math.min(1000L,
                                Math.max(0L, info.presentationTimeUs * 1000L / durationUs));
                    } else if (totalBytes > 0) {
                        // Fragmented MP4 often has no duration: use bytes read vs. file size.
                        p = (int) Math.min(990L, bytesRead * 1000L / totalBytes);
                    }
                    if (p >= 0) {
                        final int fp = p;
                        runOnUiThread(() -> {
                            progress.setProgress(fp);
                            status.setText(getString(R.string.working, fp / 10));
                        });
                    } else if (!indeterminateSet) {
                        indeterminateSet = true;
                        runOnUiThread(() -> progress.setIndeterminate(true));
                    }
                }
                ex.advance();
            }
            ok = true;
        } finally {
            ex.release();
            try {
                if (mux != null) {
                    try {
                        if (started) mux.stop();
                    } finally {
                        mux.release();
                    }
                }
            } catch (RuntimeException e) {
                if (ok) throw e; // otherwise keep the original error
            }
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (IOException ignored) {
                }
            }
        }
    }
}
