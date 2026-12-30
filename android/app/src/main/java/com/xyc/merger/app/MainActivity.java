package com.xyc.merger.app;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.TextView;

import com.xyc.merger.XYCMedia;

import java.io.*;
import java.util.*;

public class MainActivity extends Activity {
    private static final int VIDEO = 1, AUDIO = 2, SUBS = 3, SAVE = 4;
    private Uri video;
    private final List<Uri> audio = new ArrayList<Uri>(), subs = new ArrayList<Uri>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        bind(R.id.pickVideo, VIDEO);
        bind(R.id.pickAudio, AUDIO);
        bind(R.id.pickSubs, SUBS);
        findViewById(R.id.clear).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                video = null;
                audio.clear();
                subs.clear();
                refresh();
                status("");
            }
        });
        findViewById(R.id.merge).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (video == null) {
                    status("Select a video first");
                    return;
                }
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType(mp4() ? "video/mp4" : "video/x-matroska");
                i.putExtra(Intent.EXTRA_TITLE, outputName());
                startActivityForResult(i, SAVE);
            }
        });
    }

    // Typed name without unsafe characters or a video extension, plus the right one.
    private String outputName() {
        String n = ((android.widget.EditText) findViewById(R.id.name)).getText().toString()
                .replaceAll("[\\\\/:*?\"<>|]", "_").trim()
                .replaceAll("(?i)\\.(mkv|mp4)$", "");
        return (n.length() == 0 ? "merged" : n) + (mp4() ? ".mp4" : ".mkv");
    }

    private boolean mp4() {
        return ((CheckBox) findViewById(R.id.mp4)).isChecked();
    }

    private void bind(int id, final int request) {
        findViewById(id).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, request != VIDEO);
                startActivityForResult(i, request);
            }
        });
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (result != RESULT_OK || data == null) return;
        if (request == SAVE) {
            merge(data.getData());
            return;
        }
        List<Uri> picked = new ArrayList<Uri>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++)
                picked.add(data.getClipData().getItemAt(i).getUri());
        } else {
            picked.add(data.getData());
        }
        if (request == VIDEO) video = picked.get(0);
        else (request == AUDIO ? audio : subs).addAll(picked);
        refresh();
    }

    private String name(Uri uri) {
        Cursor c = getContentResolver().query(uri,
                new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null);
        try {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } finally {
            if (c != null) c.close();
        }
        return String.valueOf(uri.getLastPathSegment());
    }

    private void refresh() {
        StringBuilder s = new StringBuilder();
        if (video != null) s.append("Video: ").append(name(video)).append('\n');
        for (Uri u : audio) s.append("Audio: ").append(name(u)).append('\n');
        for (Uri u : subs) s.append("Subtitle: ").append(name(u)).append('\n');
        ((TextView) findViewById(R.id.files)).setText(s.length() == 0 ? "No files selected" : s);
    }

    private void status(String s) {
        ((TextView) findViewById(R.id.status)).setText(s);
    }

    private void busy(boolean on) {
        int[] ids = {R.id.pickVideo, R.id.pickAudio, R.id.pickSubs, R.id.replace, R.id.mp4, R.id.name, R.id.clear, R.id.merge};
        for (int id : ids) {
            findViewById(id).setEnabled(!on);
            findViewById(id).setAlpha(on ? 0.5f : 1f);
        }
        findViewById(R.id.progress).setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void merge(final Uri target) {
        final boolean replace = ((CheckBox) findViewById(R.id.replace)).isChecked();
        final boolean mp4 = mp4();
        busy(true);
        status("Merging...");
        new Thread(new Runnable() {
            public void run() {
                String message;
                List<File> temp = new ArrayList<File>();
                try {
                    String v = cache(video, temp);
                    List<String> a = new ArrayList<String>(), s = new ArrayList<String>();
                    for (Uri u : audio) a.add(cache(u, temp));
                    for (Uri u : subs) s.add(cache(u, temp));
                    File out = new File(getCacheDir(), mp4 ? "out.mp4" : "out.mkv");
                    out.delete();
                    temp.add(out);
                    XYCMedia.merge(v, a, s, out.getPath(), replace);
                    copy(new FileInputStream(out), getContentResolver().openOutputStream(target));
                    message = "Saved " + name(target);
                } catch (Throwable e) {
                    message = "Failed: " + e.getMessage();
                } finally {
                    for (File f : temp) f.delete();
                }
                final String done = message;
                runOnUiThread(new Runnable() {
                    public void run() {
                        busy(false);
                        status(done);
                    }
                });
            }
        }).start();
    }

    // The jar needs real file paths, so picked files are copied into the cache first.
    private String cache(Uri uri, List<File> temp) throws IOException {
        String n = name(uri);
        int dot = n.lastIndexOf('.');
        File f = new File(getCacheDir(), "in" + temp.size() + (dot < 0 ? "" : n.substring(dot)));
        temp.add(f);
        copy(getContentResolver().openInputStream(uri), new FileOutputStream(f));
        return f.getPath();
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        try {
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        } finally {
            in.close();
            out.close();
        }
    }
}
