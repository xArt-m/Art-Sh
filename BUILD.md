# BUILD — xArt Sh 1.05

## پیش‌نیازها

- JDK 17
- Android SDK (compileSdk 34)
- Gradle 8.7

## بیلد محلی

```bash
gradle :app:testDebugUnitTest   # تست‌های واحد (نرمال‌سازی اعداد و تشخیص شماره)
gradle :app:assembleDebug       # APK دیباگ
gradle :app:assembleRelease     # APK ریلیز (نیاز به keystore)
```

خروجی: `app/build/outputs/apk/debug/app-debug.apk`

## بیلد با GitHub Actions

فایل `.github/workflows/android.yml` روی هر push اجرا می‌شود: تست واحد + بیلد دیباگ + آپلود APK در Artifacts با نام `xArt-Sh-1.05-debug`.

برای APK ریلیز امضاشده، این Secrets را در ریپو تنظیم کنید:

| Secret | مقدار |
|---|---|
| `KEYSTORE_BASE64` | keystore به‌صورت base64 |
| `KEY_ALIAS` | نام کلید |
| `KEY_STORE_PASSWORD` | رمز keystore |
| `KEY_PASSWORD` | رمز کلید |

## مشخصات خروجی

- applicationId: `com.xart.sh.manager`
- versionName: `1.05` — versionCode: `105`
- minSdk 26 — targetSdk 34
