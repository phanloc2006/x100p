# x100p

App camera Android tự viết để dùng trên vivo X100 Pro (Kotlin, Camera2, OpenGL ES 3).

## Tải về

- [Tải x100p-v2.6.apk](https://github.com/phanloc2006/x100p/releases/latest/download/x100p-v2.6.apk) (cài trực tiếp trên Android 11+)

## Build

Mở thư mục này bằng Android Studio hoặc chạy:

```bash
./gradlew assembleDebug
```

Yêu cầu Android 11+ (`minSdk 30`, `compileSdk 35`, Java 17).

## Ghi chú

- Giao diện có 3 kiểu (Leica, Hasselblad, giao diện quen thuộc), kèm bộ LUT màu trong `app/src/main/assets/luts/`.
- Quay 4K 60fps trên máy thật dùng đường truyền trực tiếp để giữ fps ổn định.
