# PDFView

PDFView is a native Android PDF reader and annotator built with Kotlin and Jetpack Compose. Browse and zoom through documents, add styled text, handwritten signatures, images, and page notes, then save and share the edited copy. Drafts and reusable signatures stay private on your own device. Core PDF viewing and editing work offline. Created by Arjunren Von.

## Build and install

Open this folder in Android Studio and select the `app` run configuration. Use JDK 17 and install Android SDK Platform 35 and Build Tools 35.0.0. PDFView supports Android 8.0 (API 26) and newer.

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:connectedDebugAndroidTest
```

On macOS or Linux, run the same tasks with `sh ./gradlew`. The installable debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. The device tests require a connected Android emulator or test device.

## Use PDFView

1. Tap **Open PDF** or **Browse files** and choose a PDF. Scroll between pages, pinch to zoom, or use the page and fit controls.
2. Tap **Add text**, **Signature**, or **Image**, then tap the page where the item belongs. Select an item to drag, resize, edit, rotate, or delete it. Undo and redo are available in the PDF actions menu.
3. Open **Notes** to edit the document description or the notes on the current page.
4. Use **Save PDF** to choose and save a copy. Later saves update that copy. Choose **Save as…** to create another copy.
5. Choose **Share PDF** and select the original or the edited copy. Android shows the installed apps that can receive the PDF.

## Implementation

- Jetpack Compose and Material 3 provide the library, reader controls, and annotation dialogs. A custom Android view handles scroll, zoom, and direct page interaction.
- Android `PdfRenderer` renders visible tiles at the current zoom level and uses a bounded cache. Page dimensions and high-resolution tiles load on demand.
- An editor ViewModel maintains page-relative geometry and undo history. Atomic draft files and private image assets retain edits on the device, and the signature library stores reusable handwritten marks.
- PDFBox appends annotation content to a copy without resampling the original pages. Signatures are vector paths. Text overlays use transparent images to preserve Android font shaping and Unicode rendering. JPEG data is embedded directly for typical photos. Very large images are sampled to bound export memory.
- Notes export as standard PDF comments. The document description is stored in PDF metadata and is included as accompanying text when sharing. Saved visual marks remain visible in PDF readers. Reopen the original in PDFView to continue editing individual marks in its draft.
- The Android Storage Access Framework handles PDF selection and saving. Android Photo Picker handles image selection. Sharing uses a read-only FileProvider URI. Core features require no network or broad storage permission.

## Verification

The unit tests cover rotated crop boxes and EXIF image orientation. The device test exercises opening a multi-page PDF, persisting a draft, exporting styled text, ink, a rotated image, descriptions and notes, reading a FileProvider share URI, and reopening the result. It also verifies that the original file and its selectable text survive export.

## License

PDFView source is available under the [MIT License](LICENSE). Third-party libraries are distributed under their respective licenses.
