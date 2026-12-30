# ممیزی سراسری وابستگی‌ها و جلوگیری از اتصال مخفی تلگرام (xArt Sh 1.09)

## ۱. نتیجه کلی
**هیچ اتصال عملیاتی، SDK، نشست، احراز هویت، MTProto یا TDLib به تلگرام در مسیر اجرای برنامه وجود ندارد.**
تمام درخواست‌های شبکه به دامنه‌های `*.iranlms.ir` / `shgetdcmess.iranlms.ir` / `web.shad.ir` محدودند.

## ۲. اسکن URLهای موجود در `app/src/main`
| URL / دامنه | محل | نوع | وضعیت |
|---|---|---|---|
| `https://shgetdcmess.iranlms.ir` | `shad/ShadTransport.kt` | کشف Data Center شاد | مجاز، موتور شاد |
| `https://shadmessenger125.iranlms.ir` | `shad/ShadTransport.kt` | endpoint شاد | مجاز |
| `https://shadmessenger152.iranlms.ir` | `shad/ShadTransport.kt` | endpoint شاد | مجاز |
| `https://shadmessenger180.iranlms.ir` | `shad/ShadTransport.kt` | endpoint شاد | مجاز |
| `https://web.shad.ir` | `shad/IranLmsShadClient.kt` | منبع پارامترهای وب شاد | مجاز |
| `https://shstorage...` | `shad/IranLmsShadClient.kt` | آپلود/دانلود فایل شاد | مجاز |
| `http://schemas.android.com/...` | `AndroidManifest.xml` | namespace XML اندروید | غیرشبکه |

**تعداد URL تلگرامی: ۰** (لینک `@idofss` که در نسخه قبل در تنظیمات وجود داشت در ۱.۰۹ حذف شد).

## ۳. وابستگی Gradle
| وابستگی | علت | ارتباط با تلگرام |
|---|---|---|
| AndroidX Core / Activity / Compose / Navigation / Lifecycle | رابط کاربری | خیر |
| Kotlin Coroutines / Serialization JSON | پردازش ناهمزمان و پروتکل | خیر |
| OkHttp 4.12 + Logging Interceptor | حمل‌ونقل IranLMS | خیر |
| Room + KSP | کش حساب/گفتگو/پیام/قالب | خیر |
| DataStore Preferences | تنظیمات | خیر |
| Security Crypto (Keystore) | ذخیره امن نشست شاد | خیر |
| WorkManager | سینک پس‌زمینه شاد | خیر |
| Core Splashscreen | راه‌اندازی | خیر |
| JUnit / Coroutines Test | تست واحد | خیر |

**حذف‌شده نسبت به Telegram X upstream:** TDLib (`tdlib/`), `org.drinkless.tdlib.TdApi`, MTProto/TgNet (`jni/TgNetWrapper.cpp`), VoIP/TGCalls, FFmpeg/LevelDB/Lottie/WebP/Opus بومی، account/session manager تلگرام، اعلان Firebase تلگرام، `Settings*` کنترلرهای وابسته به TDLib.

## ۴. سرویس‌ها، Workerها، Repositoryها و Permissionها
- `AndroidManifest.xml`: تنها `MainActivity`، `FileProvider`، `InitializationProvider`، `SystemFgDispatcher` (WorkManager)؛ **هیچ سرویس/Receiver/پوش تلگرامی**.
- مجوزها: `INTERNET`, `ACCESS_NETWORK_STATE`, `POST_NOTIFICATIONS`, `RECORD_AUDIO`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `WAKE_LOCK` — حداقلی و مربوط به پیام‌رسانی شاد.
- `SyncWorker.kt`: فراخوانی `MessagingRepository.syncAllAccounts()`only.
- `NotificationHelper.kt`: اعلان صرفاً از پیام واقعی دریافت‌شده توسط `MessagingRepository` با deep link `xartsh://chat/{accountId}/{chatGuid}`.
- `AccountManager.kt` / `MessagingRepository.kt` / `IranLmsShadClient.kt`: تمامی متدها به حساب مالک متصل‌اند (`clientFor(chat.accountId)`).

## ۵. اجزای باقی‌مانده صرفاً برای رابط کاربری (GPLv3)
| دارایی | منشأ | مجوز | استفاده |
|---|---|---|---|
| `assets/themes/*.attheme` | Telegram X / Telegram Android | GPL-3.0-or-later | پالت رنگ (تیره/روز/آبی/مشکی)، بدون هیچ کد شبکه |
| `res/font/roboto_medium.ttf`, `roboto_extrabold.ttf` | Telegram X | GPL-3.0-or-later / Roboto Apache-2.0 | تایپوگرافی |
| `res/drawable-xxhdpi/*.webp`, `ic_send.webp`, `input_smile.webp` و … | Telegram X | GPL-3.0-or-later | آیکون‌های بصری (توجه: `input_smile` در نسخه ۱.۰۹ از کادر ارسال حذف و توسط `msg_saved` جایگزین شد) |
| `core/TelegramThemeParser.kt`, `TelegramThemeParserTest.kt` | پیاده‌سازی مستقل | GPL-3.0-or-later | خواندن فایل تم `.attheme` (فقط رنگ، بدون شبکه) |

## ۶. نکته صادقانه دربارهٔ نام‌گذاری، نه اتصال
پیشوند `Telegram` تنها در نام classes مربوط به **پارس تم** (`TelegramThemeParser`) و برخی نام پالت‌ها باقی مانده است؛ این‌ها صرفاً فرمت فایل رنگی را می‌خوانند و هیچ درخواستی ارسال نمی‌کنند. هویت برنامه «xArt Sh» است و درباره/تنظیمات صریحاً اعلام می‌کند کلاینت تلگرام نیست.
