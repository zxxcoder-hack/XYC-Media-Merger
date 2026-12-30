package com.xyc.merger;

import com.xyc.merger.XYCMedia.Frame;
import com.xyc.merger.XYCMedia.Track;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;

/** MP4 writer: moov first (streamable), one sample per chunk. */
final class Mp4 {
    static final class Out {
        Track t; int type, scale, width, height, channels = 2;
        double rate = 48000; String codec = "", lang = "und"; byte[] priv, prefix;
        List<Frame> f; long[] dts, pts, off; long start, media, length;
    }

    static byte[] n(long v, int size) { return XYCMedia.num(v, size); }
    static byte[] j(byte[]... p) { return XYCMedia.join(p); }
    static byte[] box(String type, byte[]... body) {
        byte[] b = j(body);
        return j(n(b.length + 8, 4), type.getBytes(), b);
    }
    static byte[] full(String type, int versionFlags, byte[]... body) {
        return box(type, n(versionFlags, 4), j(body));
    }

    static void parse(byte[] d, Map<Integer, byte[]> map) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(d));
        while (in.available() > 0) {
            int id = (int) XYCMedia.vint(in, true);
            byte[] b = new byte[(int) XYCMedia.vint(in, false)];
            in.readFully(b);
            map.put(id, b);
            if (id == 0xE0 || id == 0xE1 || id == 0x6D80 || id == 0x6240 || id == 0x5034) parse(b, map);
        }
    }

    static Out prepare(Track t) throws IOException {
        Out o = new Out();
        o.t = t;
        o.type = t.type;
        Map<Integer, byte[]> m = new HashMap<Integer, byte[]>();
        parse(t.entry, m);
        o.codec = new String(m.get(0x86), "US-ASCII").trim();
        o.priv = m.get(0x63A2);
        if (m.containsKey(0x22B59C)) o.lang = new String(m.get(0x22B59C), "US-ASCII").trim();
        else o.lang = "eng"; // Matroska default
        if (m.containsKey(0xB0)) {
            o.width = (int) XYCMedia.uint(m.get(0xB0));
            o.height = (int) XYCMedia.uint(m.get(0xBA));
        }
        if (m.containsKey(0x9F)) o.channels = (int) XYCMedia.uint(m.get(0x9F));
        byte[] rate = m.get(0xB5);
        if (rate != null) o.rate = rate.length == 4 ? ByteBuffer.wrap(rate).getFloat() : ByteBuffer.wrap(rate).getDouble();
        if (m.containsKey(0x6D80)) {
            if (!m.containsKey(0x4254) || XYCMedia.uint(m.get(0x4254)) != 3)
                throw new IOException("compressed MKV track: use .mkv output");
            o.prefix = m.get(0x4255);
        }
        o.scale = t.type == 1 ? 90000 : t.type == 17 ? 1000 : o.codec.equals("A_OPUS") ? 48000 : (int) o.rate;
        o.f = t.type == 17 ? text(o) : t.f;
        if (o.f.isEmpty()) throw new IOException("empty track: " + o.codec);
        return o;
    }

    static byte[] data(Out o, Frame f) throws IOException {
        byte[] d = f.data;
        if (d == null) {
            f.src.seek(f.pos);
            d = XYCMedia.read(f.src, f.len);
        }
        return o.prefix == null ? d : j(o.prefix, d);
    }

    // MP4 text samples cannot overlap, and gaps are empty samples.
    static List<Frame> text(Out o) throws IOException {
        boolean ass = o.codec.equals("S_TEXT/ASS") || o.codec.equals("S_TEXT/SSA");
        if (!ass && !o.codec.equals("S_TEXT/UTF8") && !o.codec.equals("S_TEXT/WEBVTT"))
            throw new IOException("image subtitles cannot go into MP4: use .mkv output");
        TreeMap<Long, List<Object[]>> cues = new TreeMap<Long, List<Object[]>>();
        TreeSet<Long> edges = new TreeSet<Long>();
        edges.add(0L);
        for (Frame f : o.t.f) {
            String s = new String(data(o, f), "UTF-8");
            if (ass) {
                String[] x = s.split(",", 9);
                s = x[x.length - 1].replaceAll("\\{[^}]*\\}", "").replace("\\N", "\n").replace("\\n", "\n");
            } else s = s.replaceAll("<[^>]*>", "");
            long from = Math.max(0, f.t), to = from + (f.dur > 0 ? f.dur : 2000000000L);
            if (!cues.containsKey(from)) cues.put(from, new ArrayList<Object[]>());
            cues.get(from).add(new Object[] {to, s});
            edges.add(from);
            edges.add(to);
        }
        List<Frame> out = new ArrayList<Frame>();
        List<Object[]> active = new ArrayList<Object[]>();
        for (Long at : edges) {
            for (Iterator<Object[]> i = active.iterator(); i.hasNext(); )
                if ((Long) i.next()[0] <= at) i.remove();
            if (cues.containsKey(at)) active.addAll(cues.get(at));
            StringBuilder s = new StringBuilder();
            for (Object[] c : active) s.append(s.length() > 0 ? "\n" : "").append(c[1]);
            byte[] b = s.toString().getBytes("UTF-8");
            Frame f = new Frame();
            f.t = at;
            f.key = true;
            f.data = j(n(b.length, 2), b);
            f.len = f.data.length;
            out.add(f);
        }
        o.prefix = null;
        return out;
    }

    static byte[] desc(int tag, byte[]... body) {
        byte[] b = j(body);
        return j(n(tag, 1), n(b.length, 1), b);
    }

    static byte[] sampleEntry(Out o) throws IOException {
        byte[] head = n(1, 8); // 6 reserved bytes + data reference index 1
        if (o.type == 1) {
            String[] c = o.codec.equals("V_MPEG4/ISO/AVC") ? new String[] {"avc1", "avcC"}
                    : o.codec.equals("V_MPEGH/ISO/HEVC") ? new String[] {"hvc1", "hvcC"}
                    : o.codec.equals("V_AV1") ? new String[] {"av01", "av1C"} : null;
            if (c == null) throw new IOException(o.codec + " cannot go into MP4: use .mkv output");
            return box(c[0], head, new byte[16], n(o.width, 2), n(o.height, 2), n(0x480000, 4),
                    n(0x480000, 4), n(0, 4), n(1, 2), new byte[32], n(24, 2), n(-1, 2), box(c[1], o.priv));
        }
        if (o.type == 17) {
            return box("tx3g", head, n(0, 4), n(1, 1), n(-1, 1), n(0, 4), n(0, 8),
                    n(0, 4), n(1, 2), n(0, 1), n(18, 1), n(-1, 4),
                    box("ftab", n(1, 2), n(1, 2), n(5, 1), "Serif".getBytes()));
        }
        String type = "mp4a";
        byte[] config;
        if (o.codec.equals("A_OPUS")) {
            type = "Opus";
            byte[] d = Arrays.copyOfRange(o.priv, 8, o.priv.length);
            d[0] = 0;
            XYCMedia.swap(d, 2, 2);
            XYCMedia.swap(d, 4, 4);
            XYCMedia.swap(d, 8, 2);
            config = box("dOps", d);
        } else if (o.codec.equals("A_AC3")) {
            type = "ac-3";
            byte[] d = data(o, o.f.get(0));
            int bits = (d[6] & 255) << 8 | (d[7] & 255), mode = bits >> 13, at = 3;
            if ((mode & 1) != 0 && mode != 1) at += 2;
            if ((mode & 4) != 0) at += 2;
            if (mode == 2) at += 2;
            config = box("dac3", n((d[4] & 0xC0) << 16 | (d[5] & 255) << 14 | mode << 11
                    | (bits >> (15 - at) & 1) << 10 | (d[4] & 63) >> 1 << 5, 3));
        } else {
            boolean mp3 = o.codec.equals("A_MPEG/L3");
            if (!mp3 && (!o.codec.startsWith("A_AAC") || o.priv == null))
                throw new IOException(o.codec + " cannot go into MP4: use .mkv output");
            byte[] specific = mp3 ? new byte[0] : desc(5, o.priv);
            config = full("esds", 0, desc(3, n(0, 3),
                    desc(4, n(mp3 ? 0x6B : 0x40, 1), n(0x15, 1), n(0, 11), specific), desc(6, n(2, 1))));
        }
        return box(type, head, n(0, 8), n(o.channels, 2), n(16, 2), n(0, 4),
                n(o.rate > 65535 ? 0 : (long) o.rate << 16, 4), config);
    }

    static void timing(Out o, long min) {
        int count = o.f.size();
        o.pts = new long[count];
        for (int i = 0; i < count; i++)
            o.pts[i] = Math.round((o.f.get(i).t - min) * (double) o.scale / 1e9);
        o.dts = o.pts.clone();
        Arrays.sort(o.dts);
        o.start = o.dts[0];
        long delay = 0;
        for (int i = 0; i < count; i++) delay = Math.max(delay, o.dts[i] - o.pts[i]);
        for (int i = 0; i < count; i++) {
            o.dts[i] -= o.start;
            o.pts[i] += delay - o.start;
        }
        o.media = delay;
        if (o.codec.equals("A_OPUS")) o.media += (o.priv[10] & 255) | (o.priv[11] & 255) << 8;
        long last = count > 1 ? o.dts[count - 1] - o.dts[count - 2]
                : Math.max(1, o.f.get(0).dur * o.scale / 1000000000L);
        o.length = o.dts[count - 1] + last;
    }

    static byte[] trak(Out o, int id, boolean first, long base) throws IOException {
        int count = o.f.size();
        ByteArrayOutputStream stts = new ByteArrayOutputStream(), ctts = new ByteArrayOutputStream(),
                stss = new ByteArrayOutputStream(), stsz = new ByteArrayOutputStream(),
                co = new ByteArrayOutputStream();
        int keys = 0;
        boolean reorder = false;
        for (int i = 0; i < count; i++) {
            Frame f = o.f.get(i);
            stts.write(j(n(1, 4), n((i + 1 < count ? o.dts[i + 1] : o.length) - o.dts[i], 4)));
            reorder |= o.pts[i] != o.dts[i];
            ctts.write(j(n(1, 4), n(o.pts[i] - o.dts[i], 4)));
            if (f.key) {
                stss.write(n(i + 1, 4));
                keys++;
            }
            stsz.write(n(f.len + (o.prefix == null ? 0 : o.prefix.length), 4));
            co.write(n(base + o.off[i], 8));
        }
        long shown = o.length * 1000 / o.scale, gap = o.start * 1000 / o.scale;
        byte[] matrix = j(n(0x10000, 4), n(0, 12), n(0x10000, 4), n(0, 12), n(0x40000000, 4));
        byte[] tkhd = full("tkhd", first ? 3 : 2, n(0, 8), n(id, 4), n(0, 4), n(gap + shown, 4),
                n(0, 8), n(0, 2), n(o.type, 2), n(o.type == 2 ? 0x100 : 0, 2), n(0, 2), matrix,
                n((long) o.width << 16, 4), n((long) o.height << 16, 4));
        byte[] empty = gap > 0 ? j(n(gap, 4), n(-1, 4), n(0x10000, 4)) : new byte[0];
        byte[] edts = box("edts", full("elst", 0, n(gap > 0 ? 2 : 1, 4), empty,
                n(shown, 4), n(o.media, 4), n(0x10000, 4)));
        String l = o.lang.matches("[a-z]{3}") ? o.lang : "und";
        int lang = (l.charAt(0) - 96) << 10 | (l.charAt(1) - 96) << 5 | (l.charAt(2) - 96);
        String handler = o.type == 1 ? "vide" : o.type == 2 ? "soun" : "sbtl";
        byte[] media = o.type == 1 ? full("vmhd", 1, n(0, 8))
                : o.type == 2 ? full("smhd", 0, n(0, 4)) : full("nmhd", 0);
        byte[] stbl = box("stbl",
                full("stsd", 0, n(1, 4), sampleEntry(o)),
                full("stts", 0, n(count, 4), stts.toByteArray()),
                reorder ? full("ctts", 0, n(count, 4), ctts.toByteArray()) : new byte[0],
                keys == count ? new byte[0] : full("stss", 0, n(keys, 4), stss.toByteArray()),
                full("stsc", 0, n(1, 4), n(1, 4), n(1, 4), n(1, 4)),
                full("stsz", 0, n(0, 4), n(count, 4), stsz.toByteArray()),
                full("co64", 0, n(count, 4), co.toByteArray()));
        return box("trak", tkhd, edts, box("mdia",
                full("mdhd", 0, n(0, 8), n(o.scale, 4), n(o.length, 4), n(lang, 2), n(0, 2)),
                full("hdlr", 0, n(0, 4), handler.getBytes(), n(0, 13)),
                box("minf", media, box("dinf", full("dref", 0, n(1, 4), full("url ", 1))), stbl)));
    }

    static byte[] moov(List<Out> list, long base) throws IOException {
        ByteArrayOutputStream traks = new ByteArrayOutputStream();
        long duration = 0;
        Set<Integer> seen = new HashSet<Integer>();
        for (int i = 0; i < list.size(); i++) {
            Out o = list.get(i);
            traks.write(trak(o, i + 1, seen.add(o.type), base));
            duration = Math.max(duration, (o.start + o.length) * 1000 / o.scale);
        }
        return box("moov", full("mvhd", 0, n(0, 8), n(1000, 4), n(duration, 4), n(0x10000, 4),
                n(0x100, 2), n(0, 10), n(0x10000, 4), n(0, 12), n(0x10000, 4), n(0, 12),
                n(0x40000000, 4), n(0, 24), n(list.size() + 1, 4)), traks.toByteArray());
    }

    static void write(String path, List<Track> tracks) throws IOException {
        List<Out> list = new ArrayList<Out>();
        long min = Long.MAX_VALUE;
        boolean video = false;
        for (Track t : tracks) {
            Out o = prepare(t);
            video |= t.type == 1;
            for (Frame f : o.f) min = Math.min(min, f.t);
            list.add(o);
        }
        if (!video) throw new IOException("no video track");
        for (Out o : list) {
            timing(o, min);
            o.off = new long[o.f.size()];
        }
        // interleave samples by decode time
        List<Out> order = new ArrayList<Out>();
        List<Integer> index = new ArrayList<Integer>();
        int[] next = new int[list.size()];
        long offset = 0;
        while (true) {
            int best = -1;
            double bestTime = 0;
            for (int i = 0; i < list.size(); i++) {
                Out o = list.get(i);
                if (next[i] == o.f.size()) continue;
                double time = (o.start + o.dts[next[i]]) / (double) o.scale;
                if (best < 0 || time < bestTime) { best = i; bestTime = time; }
            }
            if (best < 0) break;
            Out o = list.get(best);
            int k = next[best]++;
            o.off[k] = offset;
            offset += o.f.get(k).len + (o.prefix == null ? 0 : o.prefix.length);
            order.add(o);
            index.add(k);
        }
        byte[] ftyp = box("ftyp", "isom".getBytes(), n(512, 4), "isomiso2mp41".getBytes());
        long base = ftyp.length + moov(list, 0).length + 16; // also rejects bad codecs early
        OutputStream out = new BufferedOutputStream(new FileOutputStream(path), 1 << 16);
        try {
            out.write(ftyp);
            out.write(moov(list, base));
            out.write(j(n(1, 4), "mdat".getBytes(), n(offset + 16, 8)));
            for (int i = 0; i < order.size(); i++)
                out.write(data(order.get(i), order.get(i).f.get(index.get(i))));
        } finally {
            out.close();
        }
    }
}
