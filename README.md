# XYC Merger

A small (~22 KB) pure-Java tool that merges video, audio and subtitles into MKV or MP4.
No FFmpeg or other libraries. Streams are copied, not re-encoded.

## Quick start

    java -jar merger.jar -v movie.mp4 -a audio.m4a -s english.srt -o output.mkv

| Option | Meaning |
|---|---|
| `-v` | Video file (required) |
| `-a` | Audio file (repeatable) |
| `-s` | Subtitle file (repeatable) |
| `-o` | Output, `.mkv` or `.mp4` (must not exist) |
| `-r` | Replace the video's audio/subtitles with the ones given |

## Library

```java
import com.xyc.merger.XYCMedia;

XYCMedia.merge("movie.mp4", Arrays.asList("audio.m4a"),
        Arrays.asList("english.srt"), "output.mkv", false);
```

Throws `IOException` on failure. Malformed files can also raise runtime exceptions.

## Formats

| Input | Extensions |
|---|---|
| Video | mp4, m4v, mov, mkv, webm |
| Audio | opus, ogg (Opus only), aac, mp3, m4a, mka, ac3, wav |
| Subtitle | srt, vtt, ass, ssa, sup (PGS), mks |

Video codecs: AVC and HEVC (8/10-bit). MKV inputs keep their codec in MKV output.

## Limitations

- MP4 output: subtitles become plain text; fonts and chapters are dropped; PCM (WAV) and image subtitles are rejected.
- Fragmented MP4 is not supported.
- Subtitle tracks inside MP4 inputs are skipped.

## Project layout

    src/        library source
    android/    Android app using the jar
    merger.jar  prebuilt jar (Java 7+)

## SUP to ASS

    java -cp merger.jar com.xyc.merger.SupToAss input.sup output.ass

Bitmaps are redrawn as ASS shapes (no OCR), so the text is not editable, files are much larger,
and converting them to MP4 text subtitles does not work.

## Documentation

- [instruction.md](instruction.md): add the jar to `app/libs`
- [uses.md](uses.md): imports and code
- [faq.md](faq.md): output file names and common questions
- [CHANGELOG.md](CHANGELOG.md)

## Releases

Set the version in `build.json` and push to `main`. The jar and APK are attached to a release named after the version.
