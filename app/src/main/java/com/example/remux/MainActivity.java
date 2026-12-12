package com.example.remux;

import android.app.Activity;
import android.content.Intent;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private static final int REQ_OPEN = 1;
    private static final int REQ_SAVE = 2;

    private Uri input;
    private final List<CheckBox> boxes = new ArrayList<>();
    private LinearLayout trackList;
    private TextView status;
    private Button pickBtn, saveBtn;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        pickBtn = new Button(this);
        pickBtn.setText("Video seç");
        pickBtn.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("video/*");
            startActivityForResult(i, REQ_OPEN);
        });

        status = new TextView(this);
        status.setText("Bir video seçin.");
        status.setPadding(0, pad, 0, pad);

        trackList = new LinearLayout(this);
        trackList.setOrientation(LinearLayout.VERTICAL);

        saveBtn = new Button(this);
        saveBtn.setText("Seçilenleri yeni MP4 olarak kaydet");
        saveBtn.setEnabled(false);
        saveBtn.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("video/mp4");
            i.putExtra(Intent.EXTRA_TITLE, "remux.mp4");
            startActivityForResult(i, REQ_SAVE);
        });

        root.addView(pickBtn);
        root.addView(status);
        root.addView(trackList);
        root.addView(saveBtn);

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
            startRemux(data.getData());
        }
    }

    private void loadTracks() {
        trackList.removeAllViews();
        boxes.clear();
        saveBtn.setEnabled(false);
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
            status.setText(ex.getTrackCount() + " stream bulundu. Kopyalanacakları işaretleyin.");
            saveBtn.setEnabled(ex.getTrackCount() > 0);
        } catch (Exception e) {
            status.setText("Dosya okunamadı: " + e);
        } finally {
            ex.release();
        }
    }

    private void setBusy(boolean busy) {
        pickBtn.setEnabled(!busy);
        saveBtn.setEnabled(!busy);
    }

    private void startRemux(final Uri out) {
        setBusy(true);
        status.setText("Çalışıyor…");
        new Thread(() -> {
            String msg;
            File tmp = new File(getCacheDir(), "tmp.mp4");
            try {
                remux(tmp);
                copyToUri(tmp, out);
                msg = "Tamam. Yeni MP4 kaydedildi.";
            } catch (Exception e) {
                msg = "Hata: " + e;
            } finally {
                tmp.delete();
            }
            final String m = msg;
            runOnUiThread(() -> {
                status.setText(m);
                setBusy(false);
            });
        }).start();
    }

    private void remux(File tmp) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer mux = null;
        boolean started = false;
        try {
            ex.setDataSource(this, input, null);
            mux = new MediaMuxer(tmp.getAbsolutePath(),
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int n = ex.getTrackCount();
            int[] map = new int[n];
            int selected = 0;
            for (int i = 0; i < n; i++) {
                map[i] = -1;
                if (!boxes.get(i).isChecked()) continue;
                MediaFormat f = ex.getTrackFormat(i);
                ex.selectTrack(i);
                map[i] = mux.addTrack(f);
                selected++;
                if (f.containsKey("rotation-degrees")) {
                    mux.setOrientationHint(f.getInteger("rotation-degrees"));
                }
            }
            if (selected == 0) throw new Exception("Hiç stream seçilmedi.");

            mux.start();
            started = true;
            ByteBuffer buf = ByteBuffer.allocate(4 * 1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (true) {
                buf.clear();
                int size = ex.readSampleData(buf, 0);
                if (size < 0) break;
                info.offset = 0;
                info.size = size;
                info.presentationTimeUs = ex.getSampleTime();
                info.flags = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                        ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                int t = map[ex.getSampleTrackIndex()];
                if (t >= 0) mux.writeSampleData(t, buf, info);
                ex.advance();
            }
        } finally {
            ex.release();
            if (mux != null) {
                try {
                    if (started) mux.stop();
                } finally {
                    mux.release();
                }
            }
        }
    }

    private void copyToUri(File src, Uri dst) throws Exception {
        try (InputStream in = new FileInputStream(src);
             OutputStream out = getContentResolver().openOutputStream(dst)) {
            byte[] b = new byte[64 * 1024];
            int r;
            while ((r = in.read(b)) > 0) out.write(b, 0, r);
        }
    }
}
