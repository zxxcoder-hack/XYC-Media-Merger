# Instructions: add merger.jar to an Android app

## 1. Copy the jar

    YourProject/
      app/
        libs/
          merger.jar
        build.gradle

In Android Studio, switch the Project panel to **Project** view to see `app/libs`. Create the folder if it is missing.

## 2. Add the dependency
`app/build.gradle` (Groovy):

```groovy
dependencies {
    implementation files('libs/merger.jar')
}
```

`app/build.gradle.kts` (Kotlin DSL):

```kotlin
dependencies {
    implementation(files("libs/merger.jar"))
}
```

## 3. Sync
Click **Sync Now**, then see [uses.md](uses.md) for the code.

No storage permission is needed when files are chosen with the system picker.
If you use ProGuard/R8, no extra rules are needed because the jar does not use reflection.

## Run the sample app
Open the `android` folder in Android Studio, sync, and press Run (Android 5.0+).

## Build the jar
JDK 8, 11 or 17: `sh build.sh`. Windows (JDK 11 or 17): `build.bat`.

## Publish to GitHub
Create an empty repository on GitHub, then in this folder:

    git init
    git add .
    git commit -m "Initial release"
    git branch -M main
    git remote add origin https://github.com/YOUR_NAME/YOUR_REPO.git
    git push -u origin main
