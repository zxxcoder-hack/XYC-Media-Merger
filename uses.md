# Usage

## Imports

```java
import com.xyc.merger.XYCMedia;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
```

## API

```java
XYCMedia.merge(String video, List<String> audio, List<String> subtitles,
               String output, boolean replace) throws IOException
```

- Arguments are file paths, not `content://` URIs.
- `output` must end in `.mkv` or `.mp4` and must not already exist.
- `replace = true` drops the video's own audio (or subtitles) when you supply new ones.
- Pass an empty list when there is nothing to add.

## Java

```java
XYCMedia.merge("movie.mp4",
        Arrays.asList("hindi.m4a", "english.opus"),
        Collections.<String>emptyList(),
        "final.mkv", false);
```

## Android (inside an Activity)
Run it on a background thread:

```java
final File dir = getExternalFilesDir(null);
new Thread(new Runnable() {
    public void run() {
        String message;
        File out = new File(dir, "final.mkv");
        try {
            out.delete();
            XYCMedia.merge(new File(dir, "movie.mp4").getPath(),
                    Arrays.asList(new File(dir, "audio.m4a").getPath()),
                    Arrays.asList(new File(dir, "subs.srt").getPath()),
                    out.getPath(), false);
            message = "Saved " + out;
        } catch (Exception e) {
            out.delete();
            message = "Failed: " + e.getMessage();
        }
        android.util.Log.i("Merger", message);
    }
}).start();
```

For files picked by the user, copy each URI into the cache first, keeping its extension.
See `cache()` in `android/app/src/main/java/com/xyc/merger/app/MainActivity.java`.

## Command line

    java -jar merger.jar -v movie.mkv -a audio.opus -s subs.sup -o final.mkv
