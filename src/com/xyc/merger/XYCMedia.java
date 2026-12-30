package com.xyc.merger;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;

public final class XYCMedia {
    static final class Frame {
        long t, dur, pos; int len; boolean key; byte[] data; RandomAccessFile src;
    }
    static final class Track {
        int type; byte[] entry; List<Frame> f = new ArrayList<Frame>(); int next;
    }
    static final List<byte[]> extras = new ArrayList<byte[]>();

    static final List<RandomAccessFile> open = new ArrayList<RandomAccessFile>();

    public static void main(String[] a) {
        try {
            String v = null, o = null; boolean replace = false;
            List<String> au = new ArrayList<String>(), su = new ArrayList<String>();
            for (int i = 0; i < a.length; i++) {
                if (a[i].equals("-r")) replace = true;
                else if (a[i].equals("-v")) v = a[++i];
                else if (a[i].equals("-a")) au.add(a[++i]);
                else if (a[i].equals("-s")) su.add(a[++i]);
                else if (a[i].equals("-o")) o = a[++i];
                else throw new IOException("unknown option " + a[i]);
            }
            if (v == null || o == null) {
                System.out.println("java -jar merger.jar -v video [-a audio]... [-s subtitle]... -o out.mkv|out.mp4 [-r]");
                System.exit(2);
            }
            merge(v, au, su, o, replace);
            System.out.println("Done: " + o);
        } catch (Exception e) {
            System.err.println("Error: " + e);
            System.exit(1);
        }
    }

    /** Library entry point. Never calls System.exit. */
    public static synchronized void merge(String v, List<String> au, List<String> su, String o,
            boolean replace) throws IOException {
        boolean mp4 = o.toLowerCase(Locale.ROOT).endsWith(".mp4");
        if (!mp4 && !o.toLowerCase(Locale.ROOT).endsWith(".mkv"))
            throw new IOException("output must be .mkv or .mp4");
        if (new File(o).exists()) throw new IOException("output already exists");
        extras.clear();
        try {
            List<Track> out = new ArrayList<Track>();
            for (Track t : load(v, true))
                if (t.type == 1 || (t.type == 2 && (!replace || au.isEmpty()))
                        || (t.type == 17 && (!replace || su.isEmpty()))) out.add(t);
            for (String s : au) pick(s, 2, out);
            for (String s : su) pick(s, 17, out);
            if (mp4) Mp4.write(o, out);
            else write(o, out);
        } finally {
            for (RandomAccessFile r : open) r.close();
            open.clear();
            extras.clear();
        }
    }

    static void pick(String path, int type, List<Track> out) throws IOException {
        int before = out.size();
        for (Track t : load(path, false)) if (t.type == type) out.add(t);
        if (out.size() == before) throw new IOException("no usable track in " + path);
    }

    static List<Track> load(String p, boolean video) throws IOException {
        String x = p.substring(p.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        RandomAccessFile r = new RandomAccessFile(p, "r");
        open.add(r);
        if (x.matches("mkv|mka|mks|webm")) return mkv(r, video);
        if (x.matches("mp4|m4a|m4v|mov")) return mp4(r);
        if (r.length() > 1 << 29) throw new IOException("file too large: " + p);
        byte[] d = new byte[(int) r.length()];
        r.readFully(d);
        r.close();
        if (x.equals("opus") || x.equals("ogg")) return opus(d);
        if (x.equals("aac") || x.equals("mp3")) return raw(d, x.equals("aac"));
        if (x.equals("ac3")) return ac3(d);
        if (x.equals("sup")) return sup(d);
        if (x.equals("wav")) return wav(d);
        if (x.matches("srt|vtt")) return srt(text(d));
        if (x.matches("ass|ssa")) return ass(text(d), x);
        throw new IOException("unsupported format: " + x);
    }

    // ---------- EBML helpers ----------
    static byte[] join(byte[]... parts) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (byte[] p : parts) b.write(p, 0, p.length);
        return b.toByteArray();
    }
    static byte[] num(long v, int n) {
        byte[] b = new byte[n];
        for (int i = n - 1; i >= 0; i--, v >>= 8) b[i] = (byte) v;
        return b;
    }
    static byte[] id(int id) {
        return num(id, id > 0xFFFFFF ? 4 : id > 0xFFFF ? 3 : id > 0xFF ? 2 : 1);
    }
    static byte[] size(long n) { return num(n | 1L << 56, 8); }
    static byte[] el(int i, byte[]... body) {
        byte[] b = join(body);
        return join(id(i), size(b.length), b);
    }
    static byte[] u(int i, long v) { return el(i, num(v, 8)); }
    static byte[] str(int i, String s) throws IOException { return el(i, s.getBytes("UTF-8")); }

    static long vint(DataInput in, boolean keepMarker) throws IOException {
        int first = in.readUnsignedByte();
        if (first == 0) throw new IOException("corrupt MKV");
        int n = Integer.numberOfLeadingZeros(first) - 23;
        long v = keepMarker ? first : first & (0xFF >> n);
        boolean unknown = !keepMarker && v == (0xFF >> n);
        for (int i = 1; i < n; i++) {
            int c = in.readUnsignedByte();
            unknown &= c == 255;
            v = v << 8 | c;
        }
        return unknown ? -1 : v;
    }
    static long uint(byte[] b) {
        long v = 0;
        for (byte c : b) v = v << 8 | (c & 255);
        return v;
    }
    static byte[] read(RandomAccessFile r, long n) throws IOException {
        byte[] b = new byte[(int) n];
        r.readFully(b);
        return b;
    }

    // ---------- MKV input ----------
    static List<Track> mkv(RandomAccessFile r, boolean video) throws IOException {
        Map<Long, Track> map = new LinkedHashMap<Long, Track>();
        long scale = 1000000, cluster = 0;
        while (r.getFilePointer() < r.length()) {
            int id = (int) vint(r, true);
            long n = vint(r, false), end = r.getFilePointer() + n;
            if (id == 0x18538067 || id == 0x1F43B675 || id == 0x1549A966 || id == 0x1654AE6B) continue;
            if (n < 0 || end > r.length()) break;
            if (id == 0x2AD7B1) scale = uint(read(r, n));
            else if (id == 0xE7) cluster = uint(read(r, n));
            else if (id == 0xAE) {
                DataInputStream in = new DataInputStream(new ByteArrayInputStream(read(r, n)));
                Track t = new Track();
                long number = 0;
                ByteArrayOutputStream keep = new ByteArrayOutputStream();
                while (in.available() > 0) {
                    int c = (int) vint(in, true);
                    byte[] b = new byte[(int) vint(in, false)];
                    in.readFully(b);
                    if (c == 0xD7) number = uint(b);
                    else if (c != 0x73C5) {
                        if (c == 0x83) t.type = (int) uint(b);
                        keep.write(el(c, b));
                    }
                }
                t.entry = keep.toByteArray();
                map.put(number, t);
            } else if (id == 0xA3) {
                block(r, end, cluster, scale, map, -1, 0);
            } else if (id == 0xA0) {
                long at = -1, stop = 0, dur = 0;
                boolean key = true;
                while (r.getFilePointer() < end) {
                    int c = (int) vint(r, true);
                    long m = vint(r, false), next = r.getFilePointer() + m;
                    if (c == 0xA1) { at = r.getFilePointer(); stop = next; }
                    else if (c == 0x9B) dur = uint(read(r, m)) * scale;
                    else if (c == 0xFB) key = false;
                    r.seek(next);
                }
                if (at >= 0) {
                    r.seek(at);
                    block(r, stop, cluster, scale, map, key ? 1 : 0, dur);
                }
            } else if (video && (id == 0x1941A469 || id == 0x1043A770)) {
                extras.add(el(id, read(r, n)));
            }
            r.seek(end);
        }
        return new ArrayList<Track>(map.values());
    }

    static void block(RandomAccessFile r, long end, long cluster, long scale,
            Map<Long, Track> map, int key, long dur) throws IOException {
        Track t = map.get(vint(r, false));
        if (t == null) return;
        long time = (cluster + r.readShort()) * scale;
        int flags = r.readUnsignedByte(), count = 1, lace = flags & 6;
        if (lace != 0) count += r.readUnsignedByte();
        long[] s = new long[count];
        long sum = 0;
        for (int i = 0; i < count - 1; i++) {
            if (lace == 2) {
                int c;
                do { c = r.readUnsignedByte(); s[i] += c; } while (c == 255);
            } else if (lace == 6) {
                long p = r.getFilePointer();
                long v = vint(r, false);
                int bits = (int) (r.getFilePointer() - p) * 7;
                s[i] = i == 0 ? v : s[i - 1] + v - ((1L << (bits - 1)) - 1);
            }
            sum += s[i];
        }
        long rest = end - r.getFilePointer();
        if (lace == 4) Arrays.fill(s, rest / count);
        else s[count - 1] = rest - sum;
        long pos = r.getFilePointer();
        for (int i = 0; i < count; i++) {
            Frame f = frame(t, time, key < 0 ? (flags & 128) != 0 : key == 1);
            f.src = r; f.pos = pos; f.len = (int) s[i];
            if (t.type == 17) f.dur = dur;
            pos += s[i];
            // laced frames share a timestamp; space them by the block duration if known
            time += dur / count;
        }
    }

    static Frame frame(Track t, long time, boolean key) {
        Frame f = new Frame();
        f.t = time; f.key = key;
        t.f.add(f);
        return f;
    }

    static Track track(int type, String codec, byte[] priv, byte[]... more) throws IOException {
        Track t = new Track();
        t.type = type;
        t.entry = join(u(0x83, type), str(0x86, codec), u(0x9C, 0), str(0x22B59C, "und"),
                priv == null ? new byte[0] : el(0x63A2, priv), join(more));
        return t;
    }
    static byte[] audio(double rate, int channels) {
        return el(0xE1, el(0xB5, num(Double.doubleToLongBits(rate), 8)), u(0x9F, channels));
    }

    // ---------- MP4 input ----------
    static ByteBuffer box(ByteBuffer b, String path) {
        for (String name : path.split("/")) {
            ByteBuffer found = null;
            for (int p = b.position(); p + 8 <= b.limit(); ) {
                int n = b.getInt(p);
                if (n < 8 || n > b.limit() - p) break;
                if (b.getInt(p + 4) == ByteBuffer.wrap(name.getBytes()).getInt()) {
                    ByteBuffer d = b.duplicate();
                    d.limit(p + n).position(p + 8);
                    found = d.slice();
                    break;
                }
                p += n;
            }
            if (found == null) return null;
            b = found;
        }
        return b;
    }
    static byte[] bytes(ByteBuffer b) {
        byte[] d = new byte[b.remaining()];
        b.duplicate().get(d);
        return d;
    }

    static List<Track> mp4(RandomAccessFile r) throws IOException {
        ByteBuffer moov = null;
        for (long p = 0; p + 8 <= r.length() && moov == null; ) {
            r.seek(p);
            long n = r.readInt() & 0xFFFFFFFFL;
            int type = r.readInt(), head = 8;
            if (n == 1) { n = r.readLong(); head = 16; }
            if (n == 0) n = r.length() - p;
            if (n < head) break;
            if (type == 0x6D6F6F76) moov = ByteBuffer.wrap(read(r, n - head));
            p += n;
        }
        if (moov == null) throw new IOException("no moov box in MP4");
        ByteBuffer mvhd = box(moov, "mvhd");
        long movieScale = mvhd.getInt(mvhd.get(0) == 1 ? 20 : 12);
        List<Track> out = new ArrayList<Track>();
        for (int p = 0; p + 8 <= moov.limit() && moov.getInt(p) >= 8; p += moov.getInt(p)) {
            if (moov.getInt(p + 4) != 0x7472616B) continue; // trak
            ByteBuffer d = moov.duplicate();
            d.limit(p + moov.getInt(p)).position(p + 8);
            Track t = trak(r, d.slice(), movieScale);
            if (t != null) out.add(t);
        }
        return out;
    }

    static Track trak(RandomAccessFile r, ByteBuffer trak, long movieScale) throws IOException {
        ByteBuffer mdhd = box(trak, "mdia/mdhd"), stbl = box(trak, "mdia/minf/stbl");
        int kind = box(trak, "mdia/hdlr").getInt(8);
        boolean vid = kind == 0x76696465;
        if (!vid && kind != 0x736F756E) return null;
        long scale = mdhd.getInt(mdhd.get(0) == 1 ? 20 : 12);
        ByteBuffer stsd = box(stbl, "stsd");
        stsd.position(8);
        ByteBuffer s = stsd.slice(); // first sample entry
        String cc = new String(bytes(s), 4, 4, "ISO-8859-1");
        int skip = vid ? 86 : 36;
        if (!vid && s.getShort(16) == 1) skip = 52;
        if (!vid && s.getShort(16) == 2) skip = 72;
        s.limit(s.getInt(0)).position(skip);
        ByteBuffer kids = s.slice();
        Track t = null;
        boolean opus = cc.equals("Opus");
        if (vid) {
            byte[] dim = el(0xE0, u(0xB0, s.getShort(32) & 0xFFFF), u(0xBA, s.getShort(34) & 0xFFFF));
            String[][] codecs = {{"avcC", "V_MPEG4/ISO/AVC"}, {"hvcC", "V_MPEGH/ISO/HEVC"}, {"av1C", "V_AV1"}};
            for (String[] c : codecs) {
                ByteBuffer cfg = box(kids, c[0]);
                if (cfg != null) t = track(1, c[1], bytes(cfg), dim);
            }
        } else {
            int ch = s.getShort(24);
            double rate = (s.getInt(32) >>> 16);
            if (rate == 0) rate = scale;
            if (opus) {
                ByteBuffer o = box(kids, "dOps");
                byte[] head = join("OpusHead".getBytes(), bytes(o));
                head[8] = 1;
                swap(head, 10, 2); swap(head, 12, 4); swap(head, 16, 2);
                long delay = (o.getShort(2) & 0xFFFF) * 1000000000L / 48000;
                t = track(2, "A_OPUS", head, audio(48000, ch), u(0x56AA, delay), u(0x56BB, 80000000));
            } else if (cc.equals("ac-3")) t = track(2, "A_AC3", null, audio(rate, ch));
            else if (cc.equals("ec-3")) t = track(2, "A_EAC3", null, audio(rate, ch));
            else if (cc.equals("mp4a")) {
                ByteBuffer e = box(kids, "esds");
                e.position(4);
                int oti = 0;
                byte[] asc = null;
                while (e.hasRemaining()) {
                    int tag = e.get() & 255, len = 0, c;
                    do { c = e.get() & 255; len = len << 7 | (c & 127); } while (c > 127);
                    if (tag == 3) {
                        e.getShort();
                        int f = e.get();
                        if ((f & 128) != 0) e.getShort();
                        if ((f & 64) != 0) e.position(e.position() + (e.get(e.position()) & 255) + 1);
                        if ((f & 32) != 0) e.getShort();
                    } else if (tag == 4) {
                        oti = e.get() & 255;
                        e.position(e.position() + 12);
                    } else if (tag == 5) {
                        asc = new byte[len];
                        e.get(asc);
                    } else e.position(Math.min(e.limit(), e.position() + len));
                }
                t = oti == 0x6B || oti == 0x69 ? track(2, "A_MPEG/L3", null, audio(rate, ch))
                        : track(2, "A_AAC", asc, audio(rate, ch));
            }
        }
        if (t == null) throw new IOException("unsupported MP4 codec: " + cc);

        int packed = mdhd.getShort(mdhd.get(0) == 1 ? 32 : 20);
        String lang = "" + (char) ((packed >> 10 & 31) + 96) + (char) ((packed >> 5 & 31) + 96)
                + (char) ((packed & 31) + 96);
        if (lang.matches("[a-z]{3}")) t.entry = join(t.entry, str(0x22B59C, lang));

        long offset = 0;
        ByteBuffer el = box(trak, "edts/elst");
        if (el != null) {
            boolean v1 = el.get(0) == 1;
            for (int i = 0, p = 8; i < el.getInt(4); i++, p += v1 ? 20 : 12) {
                long dur = v1 ? el.getLong(p) : el.getInt(p);
                long start = v1 ? el.getLong(p + 8) : el.getInt(p + 4);
                if (start >= 0) { if (!opus) offset -= start; break; }
                offset += dur * scale / movieScale;
            }
        }
        ByteBuffer stsz = box(stbl, "stsz"), stts = box(stbl, "stts"), ctts = box(stbl, "ctts"),
                stsc = box(stbl, "stsc"), stss = box(stbl, "stss"), co = box(stbl, "stco");
        boolean wide = co == null;
        if (wide) co = box(stbl, "co64");
        int count = stsz.getInt(8), fixed = stsz.getInt(4);
        if (count == 0) throw new IOException("fragmented MP4 is not supported");
        long dts = 0;
        int sample = 0, te = 8, tn = 0, ce = 8, cn = 0, sc = 8, ss = 8;
        for (int chunk = 0; chunk < co.getInt(4) && sample < count; chunk++) {
            long pos = wide ? co.getLong(8 + chunk * 8) : co.getInt(8 + chunk * 4) & 0xFFFFFFFFL;
            while (sc + 12 < stsc.limit() && stsc.getInt(sc + 12) <= chunk + 1) sc += 12;
            for (int i = stsc.getInt(sc + 4); i > 0 && sample < count; i--, sample++) {
                long comp = 0;
                if (ctts != null) {
                    comp = ctts.getInt(ce + 4);
                    if (++cn >= ctts.getInt(ce)) { ce += 8; cn = 0; }
                }
                boolean key = stss == null;
                if (stss != null && ss < stss.limit() && stss.getInt(ss) == sample + 1) { key = true; ss += 4; }
                Frame f = frame(t, (long) ((dts + comp + offset) * 1e9 / scale), key);
                f.src = r; f.pos = pos;
                f.len = fixed != 0 ? fixed : stsz.getInt(12 + sample * 4);
                pos += f.len;
                dts += stts.getInt(te + 4);
                if (++tn >= stts.getInt(te)) { te += 8; tn = 0; }
            }
        }
        return t;
    }
    static void swap(byte[] b, int at, int n) {
        for (int i = at, j = at + n - 1; i < j; i++, j--) { byte x = b[i]; b[i] = b[j]; b[j] = x; }
    }

    // ---------- raw audio ----------
    static List<Track> opus(byte[] d) throws IOException {
        Track t = null;
        ByteArrayOutputStream packet = new ByteArrayOutputStream();
        int index = 0, serial = 0;
        long samples = 0;
        for (int p = 0; p + 27 <= d.length && d[p] == 'O' && d[p + 1] == 'g'; ) {
            int segs = d[p + 26] & 255, at = p + 27 + segs, sn = ByteBuffer.wrap(d, p + 14, 4).getInt();
            if (p == 0) serial = sn;
            for (int i = 0; i < segs; i++) {
                int n = d[p + 27 + i] & 255;
                if (sn == serial && at + n <= d.length) {
                    packet.write(d, at, n);
                    if (n < 255) {
                        byte[] b = packet.toByteArray();
                        packet.reset();
                        if (index == 0) {
                            if (b.length < 19 || !new String(b, 0, 8).equals("OpusHead"))
                                throw new IOException("only Opus is supported in Ogg");
                            long delay = ((b[10] & 255) | (b[11] & 255) << 8) * 1000000000L / 48000;
                            t = track(2, "A_OPUS", b, audio(48000, b[9] & 255),
                                    u(0x56AA, delay), u(0x56BB, 80000000));
                        } else if (index > 1 && b.length > 0) {
                            Frame f = frame(t, samples * 1000000000L / 48000, true);
                            f.data = b; f.len = b.length;
                            int c = (b[0] & 255) >> 3, k = b[0] & 3;
                            int one = c < 12 ? new int[] {480, 960, 1920, 2880}[c & 3]
                                    : c < 16 ? 480 << (c & 1) : 120 << (c & 3);
                            samples += one * (k == 0 ? 1 : k < 3 ? 2 : b[1] & 63);
                        }
                        index++;
                    }
                }
                at += n;
            }
            p = at;
        }
        if (t == null) throw new IOException("not an Ogg Opus file");
        return Collections.singletonList(t);
    }

    static List<Track> raw(byte[] d, boolean aac) throws IOException {
        int[] aacRates = {96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350};
        int[] br1 = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0};
        int[] br2 = {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0};
        int p = 0;
        if (d.length > 10 && d[0] == 'I' && d[1] == 'D' && d[2] == '3')
            p = 10 + (d[6] << 21 | d[7] << 14 | d[8] << 7 | d[9]);
        Track t = null;
        long samples = 0;
        while (p + 7 <= d.length) {
            int b1 = d[p + 1] & 255, b2 = d[p + 2] & 255, b3 = d[p + 3] & 255;
            int len = 0, head = 0, rate = 0, per = 1024, ch = 0;
            if ((d[p] & 255) == 255 && aac && (b1 & 0xF6) == 0xF0 && (b2 >> 2 & 15) < 13) {
                rate = aacRates[b2 >> 2 & 15];
                ch = (b2 & 1) << 2 | b3 >> 6;
                head = (b1 & 1) == 1 ? 7 : 9;
                len = (b3 & 3) << 11 | (d[p + 4] & 255) << 3 | (d[p + 5] & 255) >> 5;
            } else if ((d[p] & 255) == 255 && !aac && (b1 & 0xE6) == 0xE2 && (b2 >> 2 & 3) < 3) {
                int ver = b1 >> 3 & 3, br = (ver == 3 ? br1 : br2)[b2 >> 4];
                rate = new int[] {44100, 48000, 32000}[b2 >> 2 & 3] >> (ver == 3 ? 0 : ver == 2 ? 1 : 2);
                per = ver == 3 ? 1152 : 576;
                ch = b3 >> 6 == 3 ? 1 : 2;
                if (br > 0) len = per / 8 * br * 1000 / rate + (b2 >> 1 & 1);
            }
            if (len <= head || p + len > d.length) { p++; continue; }
            boolean info = false;
            if (t == null) {
                int object = (b2 >> 6) + 1, sfi = b2 >> 2 & 15;
                t = track(2, aac ? "A_AAC" : "A_MPEG/L3",
                        aac ? new byte[] {(byte) (object << 3 | sfi >> 1), (byte) (sfi << 7 | ch << 3)} : null,
                        audio(rate, ch));
                String start = new String(d, p, Math.min(len, 48), "ISO-8859-1");
                info = !aac && (start.contains("Xing") || start.contains("Info"));
            }
            if (!info) {
                Frame f = frame(t, samples * 1000000000L / rate, true);
                f.data = Arrays.copyOfRange(d, p + head, p + len);
                f.len = f.data.length;
                samples += per;
            }
            p += len;
        }
        if (t == null) throw new IOException("no audio frames found");
        return Collections.singletonList(t);
    }

    static List<Track> ac3(byte[] d) throws IOException {
        int[] rates = {32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384, 448, 512, 576, 640};
        Track t = null;
        long samples = 0;
        for (int p = 0; p + 8 <= d.length; ) {
            int c = d[p + 4] & 255, fs = c >> 6, code = c & 63;
            if (d[p] != 0x0B || d[p + 1] != 0x77 || fs == 3 || code > 37) { p++; continue; }
            int br = rates[code >> 1];
            int len = 2 * (fs == 0 ? br * 2 : fs == 1 ? br * 320 / 147 + (code & 1) : br * 3);
            if (p + len > d.length) break;
            int rate = new int[] {48000, 44100, 32000}[fs];
            if (t == null) {
                int bits = (d[p + 6] & 255) << 8 | (d[p + 7] & 255), mode = bits >> 13, at = 3;
                if ((mode & 1) != 0 && mode != 1) at += 2;
                if ((mode & 4) != 0) at += 2;
                if (mode == 2) at += 2;
                int ch = new int[] {2, 1, 2, 3, 3, 4, 4, 5}[mode] + (bits >> (15 - at) & 1);
                t = track(2, "A_AC3", null, audio(rate, ch));
            }
            Frame f = frame(t, samples * 1000000000L / rate, true);
            f.data = Arrays.copyOfRange(d, p, p + len);
            f.len = len;
            samples += 1536;
            p += len;
        }
        if (t == null) throw new IOException("no AC3 frames found");
        return Collections.singletonList(t);
    }

    static List<Track> wav(byte[] d) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(d).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int format = 0, channels = 0, rate = 0, align = 0, bits = 0;
        for (int p = 12; p + 8 <= d.length; ) {
            int id = b.getInt(p), n = b.getInt(p + 4);
            if (n < 0 || n > d.length - p - 8) n = d.length - p - 8;
            if (id == 0x20746D66) { // "fmt "
                format = b.getShort(p + 8) & 0xFFFF;
                channels = b.getShort(p + 10);
                rate = b.getInt(p + 12);
                align = b.getShort(p + 20);
                bits = b.getShort(p + 22);
                if (format == 0xFFFE) format = b.getShort(p + 32);
            } else if (id == 0x61746164 && align > 0) { // "data"
                if (format != 1 && format != 3) throw new IOException("unsupported WAV encoding");
                Track t = track(2, format == 1 ? "A_PCM/INT/LIT" : "A_PCM/FLOAT/IEEE", null,
                        el(0xE1, el(0xB5, num(Double.doubleToLongBits(rate), 8)), u(0x9F, channels), u(0x6264, bits)));
                int step = Math.max(1, rate / 25) * align;
                for (int at = 0; at + align <= n; at += step) {
                    Frame f = frame(t, (long) (at / align) * 1000000000L / rate, true);
                    f.data = Arrays.copyOfRange(d, p + 8 + at, p + 8 + at + Math.min(step, n - at));
                    f.len = f.data.length;
                }
                return Collections.singletonList(t);
            }
            p += 8 + n + (n & 1);
        }
        throw new IOException("not a valid WAV file");
    }

    // ---------- subtitles ----------
    // PGS (.sup): "PG", pts, dts, then type/size/data. One block per display set.
    static List<Track> sup(byte[] d) throws IOException {
        Track t = track(17, "S_HDMV/PGS", null);
        ByteArrayOutputStream set = new ByteArrayOutputStream();
        long pts = -1;
        for (int p = 0; p + 13 <= d.length && d[p] == 'P' && d[p + 1] == 'G'; ) {
            int type = d[p + 10] & 255, n = 3 + ((d[p + 11] & 255) << 8 | (d[p + 12] & 255));
            if (p + 10 + n > d.length) break;
            if (pts < 0) pts = ByteBuffer.wrap(d, p + 2, 4).getInt() & 0xFFFFFFFFL;
            set.write(d, p + 10, n);
            if (type == 0x80) { // end of display set
                Frame f = frame(t, pts * 100000 / 9, true);
                f.data = set.toByteArray();
                f.len = f.data.length;
                set.reset();
                pts = -1;
            }
            p += 10 + n;
        }
        if (t.f.isEmpty()) throw new IOException("not a valid SUP (PGS) file");
        return sorted(t);
    }
    static String text(byte[] d) throws IOException {
        boolean wide = d.length > 1 && ((d[0] == -1 && d[1] == -2) || (d[0] == -2 && d[1] == -1));
        String s = new String(d, wide ? "UTF-16" : "UTF-8");
        if (s.startsWith("\uFEFF")) s = s.substring(1);
        return s.replace("\r\n", "\n").replace('\r', '\n');
    }
    static long time(String s) {
        double v = 0;
        for (String x : s.trim().split("\\s+")[0].replace(',', '.').split(":"))
            v = v * 60 + Double.parseDouble(x);
        return Math.round(v * 1000) * 1000000;
    }
    static void line(Track t, long from, long to, String s) throws IOException {
        Frame f = frame(t, from, true);
        f.data = s.getBytes("UTF-8");
        f.len = f.data.length;
        f.dur = Math.max(1000000, to - from);
    }
    static List<Track> sorted(Track t) {
        Collections.sort(t.f, new Comparator<Frame>() {
            public int compare(Frame a, Frame b) { return Long.valueOf(a.t).compareTo(b.t); }
        });
        return Collections.singletonList(t);
    }
    static List<Track> srt(String s) throws IOException {
        Track t = track(17, "S_TEXT/UTF8", null);
        for (String block : s.split("\n[ \t]*\n")) {
            int arrow = block.indexOf("-->");
            if (arrow < 0) continue;
            int start = block.lastIndexOf('\n', arrow) + 1, eol = block.indexOf('\n', arrow);
            if (eol < 0) continue;
            String body = block.substring(eol + 1).replaceAll("<(?!/?[ibu]>)[^>]*>", "").trim();
            line(t, time(block.substring(start, arrow)), time(block.substring(arrow + 3, eol)), body);
        }
        return sorted(t);
    }
    static List<Track> ass(String s, String ext) throws IOException {
        StringBuilder head = new StringBuilder();
        List<String> events = new ArrayList<String>();
        for (String l : s.split("\n")) {
            if (l.startsWith("Dialogue:")) events.add(l.substring(9).trim());
            else if (!l.startsWith("Comment:")) head.append(l).append('\n');
        }
        Track t = track(17, ext.equals("ass") ? "S_TEXT/ASS" : "S_TEXT/SSA", head.toString().getBytes("UTF-8"));
        int order = 0;
        for (String e : events) {
            String[] x = e.split(",", 4);
            if (x.length == 4) line(t, time(x[1]), time(x[2]), (order++) + "," + x[0] + "," + x[3]);
        }
        return sorted(t);
    }

    // ---------- MKV output ----------
    static void write(String path, List<Track> tracks) throws IOException {
        long min = 0, max = 0;
        boolean hasVideo = false;
        for (Track t : tracks) {
            hasVideo |= t.type == 1;
            for (Frame f : t.f) {
                min = Math.min(min, f.t);
                max = Math.max(max, f.t + f.dur);
            }
        }
        if (!hasVideo) throw new IOException("no video track");
        RandomAccessFile o = new RandomAccessFile(path, "rw");
        o.write(el(0x1A45DFA3, str(0x4282, "matroska"), u(0x4287, 4), u(0x4285, 2)));
        o.write(id(0x18538067));
        long sizeAt = o.getFilePointer();
        o.write(size(0));
        long base = o.getFilePointer();
        byte[] seek = seekHead(0);
        o.write(seek);
        o.write(el(0x1549A966, u(0x2AD7B1, 1000000),
                el(0x4489, num(Double.doubleToLongBits((max - min) / 1e6), 8)),
                str(0x4D80, "merger"), str(0x5741, "merger")));
        ByteArrayOutputStream entries = new ByteArrayOutputStream();
        for (int i = 0; i < tracks.size(); i++)
            entries.write(el(0xAE, u(0xD7, i + 1), u(0x73C5, i + 1), tracks.get(i).entry));
        o.write(el(0x1654AE6B, entries.toByteArray()));
        for (byte[] x : extras) o.write(x);

        ByteArrayOutputStream cues = new ByteArrayOutputStream(), body = new ByteArrayOutputStream();
        long clusterTime = 0;
        while (true) {
            int n = -1;
            for (int i = 0; i < tracks.size(); i++) {
                Track t = tracks.get(i);
                if (t.next < t.f.size() && (n < 0 || t.f.get(t.next).t < tracks.get(n).f.get(tracks.get(n).next).t)) n = i;
            }
            if (n < 0) break;
            Track t = tracks.get(n);
            Frame f = t.f.get(t.next++);
            long ms = (f.t - min + 500000) / 1000000, rel = ms - clusterTime;
            boolean videoKey = t.type == 1 && f.key;
            if (body.size() == 0 || rel > 30000 || rel < -30000 || body.size() > 8 << 20 || (videoKey && rel > 1000)) {
                flush(o, body);
                clusterTime = ms;
                rel = 0;
                body.write(u(0xE7, ms));
                if (videoKey)
                    cues.write(el(0xBB, u(0xB3, ms), el(0xB7, u(0xF7, n + 1), u(0xF1, o.getFilePointer() - base))));
            }
            byte[] data = f.data;
            if (data == null) {
                f.src.seek(f.pos);
                data = read(f.src, f.len);
            }
            boolean group = f.dur > 0;
            byte[] block = join(num(0x80 | (n + 1), 1), num(rel, 2),
                    num(!group && f.key ? 0x80 : 0, 1), data);
            body.write(group ? el(0xA0, el(0xA1, block), u(0x9B, f.dur / 1000000)) : el(0xA3, block));
        }
        flush(o, body);
        long cueAt = o.getFilePointer() - base;
        o.write(el(0x1C53BB6B, cues.toByteArray()));
        long length = o.getFilePointer() - base;
        o.seek(sizeAt);
        o.write(size(length));
        o.write(seekHead(cueAt));
        o.close();
    }
    static byte[] seekHead(long cueAt) {
        return el(0x114D9B74, el(0x4DBB, el(0x53AB, id(0x1C53BB6B)), u(0x53AC, cueAt)));
    }
    static void flush(RandomAccessFile o, ByteArrayOutputStream body) throws IOException {
        if (body.size() > 0) o.write(el(0x1F43B675, body.toByteArray()));
        body.reset();
    }
}
