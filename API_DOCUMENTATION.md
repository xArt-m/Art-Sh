# API Documentation — Shad (IranLMS) integration in xArt Sh

## وضعیت کلی

شاد **مستندات رسمی و پایدار برای کلاینت ثالث ندارد**. پروتکل زیر از کلاینت‌های عمومی غیررسمی استخراج شده و ممکن است بدون اطلاع تغییر کند:

- مستندات MAXRubika (شاد): https://meh2rab.github.io/maxrubika/shad/shad-methods-other/
- Esi098/Shad-api (GitHub): استخراج از باندل وب شاد 4.4.26، راستی‌آزمایی‌شده روی API زنده
- shad-serializer-laravel (Packagist): ساختار رمزنگاری و ارسال درخواست
- HoseanRC/shad-api و aioshad (PyPI): متدهای سطح بالا

## پروتکل (IranLMS API v6)

هر عملیات یک POST با envelope زیر است:

```json
{
  "api_version": "6",
  "auth": "<session token>",
  "data_enc": "<AES-256-CBC base64 of {method, input, client}>",
  "sign": "<RSA-SHA256 base64 of data_enc>"
}
```

- `data_enc`: AES-256-CBC با IV صفر؛ کلید از توکن نشست اشتقاق می‌شود (رجوع به بخش «نیازمند راستی‌آزمایی»).
- `sign`: امضای RSA-SHA256 روی ciphertext با کلید خصوصی کلاینت.
- آدرس پایه با `getDCs` کشف و روی خطا چرخانده می‌شود. آدرس‌های عمومی شناخته‌شده:
  - `https://shadmessenger2.iranlms.ir`
  - `https://shgetdcmess.iranlms.ir`
- ورود: `sendCode(phone)` → `signIn(phone, code, phone_code_hash, public_key)` → توکن نشست با RSA-OAEP(SHA-1) و کلید عمومی کلاینت رمز شده و با کلید خصوصی باز می‌شود → `registerDevice` → `getUserInfo`.
- متدها: `getChats`, `getMessages`, `getChatUpdates`, `sendMessage`, `deleteMessages`, `editMessage`, `forwardMessage`, `uploadFile`, `sendFile`, `downloadFile`, `markRead`, `logout`.

## ⚠️ نیازمند راستی‌آزمایی قبل از انتشار

1. **اشتقاق کلید AES** (`shad/ShadKeyDerivation.kt`): پیاده‌سازی فعلی `SHA-256(auth)` است و به‌عنوان **تأییدنشده** علامت خورده. تبدیل دقیق توکن→کلید از باندل وب شاد گرفته می‌شود و باید بایت‌به‌بایت با باندل زنده و یک حساب واقعی مقایسه شود.
2. **نام فیلدهای پاسخ** (`IranLmsShadClient`): بر اساس کلاینت‌های عمومی با چند کلید جایگزین خوانده می‌شوند؛ باید با پاسخ‌های زنده نسخه فعلی شاد تطبیق داده شوند.
3. **آپلود فایل**: متد `uploadFile` در پیاده‌سازی فعلی به‌صورت base64 در envelope ارسال می‌شود؛ endpoint دقیق آپلود چندبخشی باید از باندل زنده تأیید شود.
4. **WebSocket به‌روزرسانی**: همگام‌سازی فعلی polling با `getChatUpdates` است؛ کانال WebSocket باید روی سرویس زنده تأیید شود.

تا زمان تأیید این موارد، اپ خطاهای واقعی سرور را نمایش می‌دهد و هیچ موفقیتی جعل نمی‌شود.

## امنیت نشست

- توکن `auth` و کلید خصوصی فقط در `EncryptedSharedPreferences` (Android Keystore, AES-256-GCM) ذخیره می‌شوند.
- رمزهای دومرحله‌ای فقط در گاوصندوق رمزنگاری‌شده و فقط برای حساب وابسته، با تأیید صریح اپراتور استفاده می‌شوند.
- هیچ توکن/رمز/کلیدی در لاگ، دیتابیس Room یا Git قرار نمی‌گیرد.
