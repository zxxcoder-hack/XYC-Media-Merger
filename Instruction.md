# Instructions

## Run the jar
1. Install Java 7 or newer.
2. Put `merger.jar` and your files in one folder.
3. Run: `java -jar merger.jar -v video.mkv -a audio.opus -s subs.ass -o final.mkv`

## Build from source
Install JDK 8, 11 or 17, then run `sh build.sh` (Linux/macOS) or `build.bat` (Windows, JDK 11 or 17).

## Android app
1. Open the `android` folder in Android Studio and let Gradle sync.
2. Press Run (Android 5.0+).
3. Select a video, add audio and subtitles, optionally tick "Save as MP4", then tap Merge.

Keep free space of at least twice the total input size, and stay in the app until it says "Saved".

## Publish to GitHub
Create an empty repository on GitHub, then in this folder:

    git init
    git add .
    git commit -m "Initial release"
    git branch -M main
    git remote add origin https://github.com/YOUR_NAME/YOUR_REPO.git
    git push -u origin main
