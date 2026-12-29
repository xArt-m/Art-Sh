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

## محیط بیلد و محدودیت‌های شبکه (به‌روزرسانی ممیزی)

- این ریپو Gradle Wrapper ندارد؛ CI با `setup-gradle` نسخه 8.7 نصب می‌کند.
  برای بیلد مستقل: یک‌بار با Gradle 8.7 اجرا کنید: `gradle wrapper --gradle-version 8.7`
- هاست‌های لازم برای بیلد کامل: `dl.google.com` (Android SDK + وابستگی‌های Google)،
  `repo.maven.apache.org` (Maven Central)، `services.gradle.org` / `plugins.gradle.org` (Gradle و پلاگین‌ها)، به‌علاوه دانلود JDK و Android SDK.
- **محدودیت محیط‌های ماشین مجازی این پروژه:** فقط `github.com` در دسترس است و
  هاست‌های بالا مسدودند؛ بیلد محلی Android در چنین محیطی ممکن نیست (نه خطای کد).
  بررسی شد: JDK/Android SDK/Gradle از پیش نصب نیستند.
- GitHub Actions جدا از کد است: تا وقتی Billing اکانت (spending limit / پرداخت)
  در وضعیت ناموفق باشد، جاب‌ها شروع نمی‌شوند («job was not started…»).
  این محدودیت با اصلاح کد رفع نمی‌شود و نیازمند اقدام صاحب اکانت در Billing است.
