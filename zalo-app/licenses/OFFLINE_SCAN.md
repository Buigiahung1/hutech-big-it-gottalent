# Bundled offline scanner

The Android scanner processes user-selected inputs on the device. It does not fetch a
URL in a QR code or send OCR text to a service. No model is downloaded at runtime.

| Artifact | Upstream | SHA-256 |
| --- | --- | --- |
| zxing-core-3.5.3.jar | [ZXing core 3.5.3](https://github.com/zxing/zxing/tree/zxing-3.5.3/core) | 8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82 |
| tesseract4android-4.9.0.aar | [Tesseract4Android 4.9.0](https://github.com/adaptech-cz/Tesseract4Android), [JitPack artifact](https://jitpack.io/cz/adaptech/tesseract4android/tesseract4android/4.9.0/tesseract4android-4.9.0.aar) | bce5d6413a1a5ae3d7240033fbbc851ba3217d0a08d9769400e17a077f42cb2a |
| vie.traineddata | [Tesseract tessdata_fast 4.1.0 Vietnamese](https://github.com/tesseract-ocr/tessdata_fast/blob/4.1.0/vie.traineddata) | 79df64caf7bcfb2a27df5042ecb6121e196eada34da774956995747636d5bfa1 |

See [Apache 2.0](Apache-2.0.txt). The AAR also includes native
Leptonica, JPEG and PNG libraries. Review their upstream notices and redistribution
requirements before a public release. The app includes no third-party pretrained YOLO
or Transformer checkpoint. The tiny models are trained by the scripts in training/.
