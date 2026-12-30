# FAQ

## How do I set a custom output file name?

**Command line:** put the name after `-o`. Use quotes if it has spaces.

    java -jar merger.jar -v movie.mkv -a audio.opus -o "My Movie (Hindi).mp4"

**Java:** the fourth argument is the output path.

```java
String name = "My Movie";
File out = new File(outputDir, name + ".mkv");
XYCMedia.merge(videoPath, audioPaths, subtitlePaths, out.getPath(), false);
```

**Sample app:** type it in **Output file name** before tapping Merge. Leave it empty for `merged`.
The extension is added for you. You can still edit the name in the save screen.

## Can the extension be anything?
No. It must be `.mkv` or `.mp4`, and it selects the format.

## Why does it say "output already exists"?
The jar never overwrites. Choose another name or delete the old file first:

```java
if (out.exists() && !out.delete()) throw new IOException("Cannot delete " + out);
```

Make sure the output is not one of your input files before deleting it.

## Which characters should I avoid?
`\ / : * ? " < > |` are not safe in file names on all systems.

## Why does .sup fail with MP4?
PGS subtitles are pictures. Use `.mkv`.

## My input is MKV with ASS subtitles and I name the output .mp4. What happens?
It merges, and the file is converted to a real MP4:

- Video and audio are copied without quality loss.
- ASS subtitles become plain text: fonts, colors, positions and effects are lost.
- Positioned signs appear as ordinary lines, and drawing commands may show up as odd text.
- Attached fonts and chapters are dropped.
- Your input file is not changed.

To keep the styling, use `.mkv`.

## I typed "movie.mp4" in the app but did not tick "Save as MP4"
You get `movie.mkv`. In the app, the checkbox decides the format, not the typed extension.
On the command line, the extension of `-o` decides.

## Can I just rename .mkv to .mp4?
No. Renaming does not change the contents. Merge to a new `.mp4` instead:

    java -jar merger.jar -v movie.mkv -o movie.mp4

## What if I use .avi or another extension?
The jar stops with `output must be .mkv or .mp4`.

## Which inputs can make an MP4 merge fail?
Image subtitles (PGS), and audio or video codecs the MP4 writer lacks, such as FLAC, PCM, E-AC3 or VP9.
This includes tracks already inside your input MKV. Use `.mkv`.

## Are the video's existing tracks kept?
Yes. Added tracks come after them. With `-r`, new audio replaces the old audio and new
subtitles replace the old subtitles. There is no option to only remove tracks.

## Are track names and languages kept?
MKV output keeps them for tracks from MKV inputs. MP4 output keeps languages but not track names.

## Can I fix audio or subtitle delay?
Not with this jar. Correct the timing of the file before merging.

## Is anything re-encoded?
No. Video and audio are copied, so the output is roughly the size of the inputs combined.

## The merge failed and left a broken file
Delete it before trying again.

## What is the 5th argument of merge()?

```java
XYCMedia.merge(video, audios, subtitles, output, replace);
```

`replace` decides what happens to the tracks already inside the video. It is the same as `-r`.

| Value | Result |
|---|---|
| `false` | Keeps the video's audio and subtitles, and adds yours after them |
| `true` | Uses your audio instead of the old audio, and your subtitles instead of the old ones |

Audio and subtitles are handled separately. With `true` and only new audio, the old subtitles are kept.
An empty list never removes anything.

Example: the video has English audio and you add Hindi.
`false` gives English and Hindi. `true` gives Hindi only.

## How do I publish a release?
Change `version` in `build.json` (for example `1.0.1`) and push to `main`. GitHub Actions builds the
jar and APK and creates a release with that name. An existing release is never overwritten.

## Why won't a newer APK install over the old one?
The workflow builds a debug APK, and each run may sign it with a different key. Uninstall the old app first.
For distribution, set up a release signing key.
