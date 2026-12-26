# RDX CAM

Android camera app built with Kotlin and CameraX, aimed at the Samsung Galaxy A17 5G (minSdk 29).

**Status:** first version. The image processing code passes its unit tests on a computer.
The Android app has **not** yet been compiled, and nothing has been tested on a phone.

## Architecture

    Camera (CameraX) -> JPEG in app storage -> PhotoProcessor (one at a time)
        -> original saved to Pictures/RDX CAM
        -> Segmenter (MediaPipe) -> Enhancer -> PortraitBlur -> enhanced JPEG

| File (under app/src/main/java/com/rdxcam) | Purpose |
|---|---|
| camera/CameraController.kt | Preview, capture, zoom, flash, focus, exposure, lens check |
| processing/core/Enhancer.kt | Exposure, noise reduction, sharpening |
| processing/core/PortraitBlur.kt | Mask edge refinement and background blur |
| processing/Segmenter.kt | On-device person segmentation (GPU, CPU fallback) |
| processing/PhotoProcessor.kt | Background pipeline and crash recovery |
| data/PhotoStore.kt, Settings.kt | Gallery storage and preferences |
| ui/ | Camera, gallery, comparison and settings screens |

## What to expect

- **AI:** a neural network finds the person and skin. Enhancement itself is conventional image
  processing: no face generation, reshaping or beautification. It cannot invent lost detail and
  will not match Samsung's multi-frame processing, especially at night.
- **2X:** a digital crop unless the phone reports a telephoto lens (the A17 5G has none).
- **Protect mode:** the preview is not blurred; blur is applied to the saved photo.
  The model works best on people at selfie to half-body distance. Check hair edges.
- **Resolution:** processing is capped at about 13 MP to limit memory.
- **NNAPI:** not used, as Android 15 deprecated it.

## Get an APK without a computer (GitHub)

1. On github.com create a repository, then upload `RDX-CAM.zip` with **Add file > Upload files**.
2. Open **Code > Codespaces > Create codespace** and run in its terminal:

       unzip RDX-CAM.zip && cp -r RDX-CAM/. . && rm -rf RDX-CAM RDX-CAM.zip
       git add -A && git commit -m "RDX CAM" && git push

3. Open the **Actions** tab. When *Build APK* turns green, download `RDX-CAM-apk`,
   unzip it on the phone and open the APK (allow "install unknown apps").
4. If it fails, copy the first error from the log and send it back to be fixed.

## Android Studio

1. Unzip, then **File > Open** the `RDX-CAM` folder. Use a current Android Studio with JDK 17+.
2. Install SDK Platform 36 if asked, and let Gradle sync (needs internet).
3. Enable USB debugging on the phone, connect it, press **Run**.
4. APK: `./gradlew assembleDebug` -> `app/build/outputs/apk/debug/app-debug.apk`

Upload from a computer:

    git init && git add -A && git commit -m "RDX CAM"
    git branch -M main
    git remote add origin https://github.com/YOUR_NAME/rdx-cam.git
    git push -u origin main

## Release APK

    keytool -genkeypair -v -keystore release.jks -alias rdx -keyalg RSA -keysize 2048 -validity 10000

Create `keystore.properties` in the project root (both files are git-ignored; back them up):

    storeFile=release.jks
    storePassword=...
    keyAlias=rdx
    keyPassword=...

Then `./gradlew assembleRelease`.

GitHub debug builds are signed with a new key on each run, so uninstall the old app before
installing a newer one. Photos stay in Pictures/RDX CAM, but the reinstalled app no longer
lists them; they remain visible in Samsung Gallery.

## Model and privacy

`selfie_multiclass_256x256.tflite` (Google MediaPipe, Apache-2.0) is downloaded at build time from
[Hugging Face](https://huggingface.co/litert-community/MediaPipe-ImageSegmenter-Selfie-Multiclass).
Auto AI also uses `realesr-general-x4v3.onnx` (Real-ESRGAN, copyright Xintao Wang, BSD-3-Clause),
downloaded from [Hugging Face](https://huggingface.co/gagni/real-esrgan-general-x4v3-onnx) and run
with ONNX Runtime on the whole photo, followed by a light colour grade. The app has no internet permission.

## Phone test checklist

- [ ] Rear and front preview, tap focus, exposure slider, flash
- [ ] 1X and 2X in Photo and Protect
- [ ] Protect: face sharp, natural hair and shoulder edges
- [ ] Original vs Enhanced in daylight and low light
- [ ] Rotate, take a call, leave and return during processing
- [ ] Gallery: open, share, delete
