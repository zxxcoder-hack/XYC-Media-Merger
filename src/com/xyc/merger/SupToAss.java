package com.xyc.merger;

import java.io.*;
import java.util.*;

/** PGS (.sup) to ASS. Bitmaps become ASS vector drawings: same look, not editable text (no OCR). */
public final class SupToAss {
    public static void main(String[] args) {
        if (args.length != 2) {
            System.out.println("java -cp merger.jar com.xyc.merger.SupToAss input.sup output.ass");
            System.exit(2);
        }
        try {
            convert(args[0], args[1]);
            System.out.println("Done: " + args[1]);
        } catch (Exception e) {
            System.err.println("Error: " + e);
            System.exit(1);
        }
    }

    public static void convert(String sup, String ass) throws IOException {
        if (new File(ass).exists()) throw new IOException("output already exists");
        Map<Integer, int[]> palettes = new HashMap<Integer, int[]>();
        Map<Integer, ByteArrayOutputStream> objects = new HashMap<Integer, ByteArrayOutputStream>();
        List<int[]> shown = new ArrayList<int[]>(); // object id, x, y
        List<String[]> pending = new ArrayList<String[]>();
        int palette = 0, width = 1920, height = 1080;
        long time = 0, start = 0;
        StringBuilder events = new StringBuilder();
        DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(sup)));
        try {
            while (in.read() == 'P' && in.read() == 'G') {
                long pts = (in.readInt() & 0xFFFFFFFFL) / 90;
                in.readInt();
                int type = in.readUnsignedByte();
                byte[] d = new byte[in.readUnsignedShort()];
                in.readFully(d);
                if (type == 0x16) { // composition
                    time = pts;
                    width = u16(d, 0);
                    height = u16(d, 2);
                    palette = d[9] & 255;
                    shown.clear();
                    for (int i = 0, p = 11; i < (d[10] & 255); i++) {
                        shown.add(new int[] {u16(d, p), u16(d, p + 4), u16(d, p + 6)});
                        p += (d[p + 3] & 128) != 0 ? 16 : 8;
                    }
                } else if (type == 0x14) { // palette: id, version, then (index, Y, Cr, Cb, alpha)
                    int[] colors = palettes.get(d[0] & 255);
                    if (colors == null) palettes.put(d[0] & 255, colors = new int[256]);
                    for (int p = 2; p + 5 <= d.length; p += 5)
                        colors[d[p] & 255] = argb(d[p + 1] & 255, d[p + 2] & 255, d[p + 3] & 255, d[p + 4] & 255);
                } else if (type == 0x15) { // object, possibly split over several segments
                    int id = u16(d, 0);
                    boolean first = (d[3] & 128) != 0;
                    if (first) objects.put(id, new ByteArrayOutputStream());
                    int skip = first ? 7 : 4; // first part: 3 length bytes before width
                    if (objects.containsKey(id)) objects.get(id).write(d, skip, d.length - skip);
                } else if (type == 0x80) { // end of display set
                    emit(events, pending, start, time);
                    start = time;
                    int[] colors = palettes.get(palette);
                    for (int[] s : shown)
                        if (colors != null && objects.containsKey(s[0]))
                            draw(pending, objects.get(s[0]).toByteArray(), colors, s[1], s[2]);
                }
            }
        } finally {
            in.close();
        }
        emit(events, pending, start, start + 3000);
        if (events.length() == 0) throw new IOException("no subtitles found in " + sup);
        Writer out = new OutputStreamWriter(new FileOutputStream(ass), "UTF-8");
        try {
            out.write("[Script Info]\nScriptType: v4.00+\nPlayResX: " + width + "\nPlayResY: " + height
                    + "\nScaledBorderAndShadow: yes\n\n[V4+ Styles]\n"
                    + "Format: Name, Fontname, Fontsize, PrimaryColour, Outline, Shadow, Alignment\n"
                    + "Style: Default,Arial,20,&H00FFFFFF,0,0,7\n\n[Events]\n"
                    + "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n");
            out.write(events.toString());
        } finally {
            out.close();
        }
    }

    private static int u16(byte[] d, int p) {
        return (d[p] & 255) << 8 | (d[p + 1] & 255);
    }

    // BT.709; colors are rounded to fewer levels to keep the output small. Result: AABBGGRR for ASS.
    private static int argb(int y, int cr, int cb, int alpha) {
        double l = 1.164 * (y - 16);
        int r = level(l + 1.793 * (cr - 128));
        int g = level(l - 0.213 * (cb - 128) - 0.533 * (cr - 128));
        int b = level(l + 2.112 * (cb - 128));
        int a = level(alpha);
        return a < 32 ? 0 : (255 - a) << 24 | b << 16 | g << 8 | r;
    }

    private static int level(double v) {
        int x = (int) Math.max(0, Math.min(255, v));
        return (x >> 6) * 85;
    }

    // Decodes the run-length data and collects one drawing per color.
    private static void draw(List<String[]> out, byte[] d, int[] colors, int x, int y) {
        Map<Integer, StringBuilder> shapes = new LinkedHashMap<Integer, StringBuilder>();
        int w = u16(d, 0), col = 0, row = 0;
        for (int p = 4; p < d.length; ) {
            int color = d[p++] & 255, run = 1;
            if (color == 0) {
                int c = d[p++] & 255;
                if (c == 0) {
                    row++;
                    col = 0;
                    continue;
                }
                run = c & 63;
                if ((c & 64) != 0) run = run << 8 | (d[p++] & 255);
                if ((c & 128) != 0) color = d[p++] & 255;
            }
            run = Math.min(run, w - col);
            int argb = colors[color];
            if (argb != 0 && run > 0) {
                StringBuilder s = shapes.get(argb);
                if (s == null) shapes.put(argb, s = new StringBuilder("m 0 0"));
                int x2 = col + run, y2 = row + 1;
                s.append(" m ").append(col).append(' ').append(row).append(" l ").append(x2).append(' ').append(row)
                        .append(' ').append(x2).append(' ').append(y2).append(' ').append(col).append(' ').append(y2);
            }
            col += run;
        }
        for (Map.Entry<Integer, StringBuilder> e : shapes.entrySet()) {
            int c = e.getKey();
            out.add(new String[] {String.format(Locale.ROOT,
                    "{\\an7\\pos(%d,%d)\\bord0\\shad0\\1c&H%06X&\\1a&H%02X&\\p1}", x, y, c & 0xFFFFFF, c >>> 24)
                    + e.getValue()});
        }
    }

    private static void emit(StringBuilder events, List<String[]> pending, long from, long to) {
        for (String[] s : pending)
            events.append("Dialogue: 0,").append(clock(from)).append(',').append(clock(to))
                    .append(",Default,,0,0,0,,").append(s[0]).append('\n');
        pending.clear();
    }

    private static String clock(long ms) {
        return String.format(Locale.ROOT, "%d:%02d:%02d.%02d",
                ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms / 10 % 100);
    }
}
