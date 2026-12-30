# ممیزی اتصال «سورس اصلی Telegram X ← موتور شاد» (مبنای تصمیم فنی نسخه ۱.۱۱)

تاریخ: ۲۰۲۶-۱۲-۳۰ — مبنای سورس Telegram X: `TGX-Android/Telegram-X` کامیت `ec7971cf821afc81822eb6e1bfb8d2e668f44e8a` (۲۰۲۶-۱۲-۲۱).

این سند فقط اندازه‌گیری واقعی سورس است؛ هیچ حدس یا برآورد بدون شمارش در آن نیست.

## ۱. اندازه واقعی سورس Telegram X که باید «حفظ» شود

| سنجه | مقدار واقعی (شمارش‌شده) |
|---|---|
| خطوط سورس Java/Kotlin در `app/src/main/java` | **۵۲۴٬۶۲۶** خط |
| فایل‌های سورس | ۱٬۱۱۲ (۱٬۱۰۲ Java + ۱۴ Kotlin با شمارش کامل) |
| کنترلرهای صفحه در `ui/*.java` | **۱۲۰ فایل** |
| `MessagesController.java` (صفحه چت) | ۱۳٬۳۴۹ خط |
| `ProfileController.java` | ۶٬۸۱۷ خط |
| `ChatsController.java` (صفحه اصلی) | ۳٬۱۸۳ خط |
| `InputView.java` (کادر نوشتن + ایموجی) | ۳٬۰۷۱ خط |
| `Tdlib.java` (لایه داده/شبکه TGX) | ۱۳٬۰۴۹ خط |
| `TdlibManager.java` | ۲٬۷۷۳ خط |
| `MainActivity.java` + `NavigationController.java` + `DrawerController.java` | ۱٬۸۰۹ + ۱٬۷۲۱ + ۱٬۵۵۹ خط |
| پکیج‌های سطح‌بالای `org/thunderdog/challegram` | ۲۸ پکیج |
| فایل‌های سورس که مستقیماً `Tdlib`/`TdApi` را صدا می‌زنند | **۵۶۳ از ۱٬۱۱۶** |
| فایل‌های واردکننده `telegram.Tdlib` | ۳۳۱ |
| کلاس‌های متمایز `TdApi.*` ارجاع‌شده | **۱٬۸۲۳ کلاس** |
| فراخوانی‌های `send/sendSync/sendFast/sendAsync(new TdApi.X)` | **۶۷۷ مورد** |
| بسته‌بندی بستهٔ TDlib | ۴۹ import متمایز از `tgx.td.*` |

## ۲. ساخت واقعی Telegram X چه چیزهایی لازم دارد که در این مخزن نیست

| نیاز | وضعیت واقعی در `TGX-Android/Telegram-X@ec7971c` |
|---|---|
| Gradle / AGP / Kotlin | Gradle **9.9.4** (wrapper)، Java toolchain **25**، `compileSdk/targetSdk 37` |
| Build tools / NDK / CMake | build-tools **37.0.0**، NDK **30.0.16248370**، CMake 3.22.1 |
| ماژول‌های submodule | `tdlib`, `vkryl/td` (۴۹ import)، `vkryl/android`, `vkryl/core`, `vkryl/leveldb`, `vkryl/annotation`, `tgcalls` — همه در clone بدون submodule **خالی** هستند |
| کد بومی (JNI) | `app/jni/third_party`: ffmpeg, libvpx, opus, opusfile, flac, ogg, libyuv, webp, lz4, tlottie, boost-regex, webrtc, openh264, abseil, libsrtp, tgcalls, rnnoise — همه submodule جدا |
| کد تولیدشده در زمان بیلد | `generateThemes` (`ColorId.kt`, `PropertyId.kt` از فایل‌های `.tgx-theme`), `generateLangFunctions`, `generateEmojiSets`, `GenerateExceptions` |
| منابع/دارایی‌ها | `app/src/main/resources` / تم‌ها / فونت‌ها / ایموجی‌ها و لایسنس/`thirdparty` با کتابخانه‌های اختصاصی |
| API tokens | `validateApiTokens` + `google-services.json` (برای Push/Firebase) |

## ۳. معنای فنی «حفظ رابط Telegram X و جایگزینی فقط موتور»

لایه‌ای که باید عوض شود تا «موتور تلگرام → موتور شاد» اتفاق بیفتد، در TGX بین UI و شبکه چنین است:

```
120 Controller (Java) ──► telegram.* (TdlibManager, ...) ──► Tdlib.java (13,049 خط) ──► TdApi 1,823 کلاس ──► libtdjson.so (TDlib C++/MTProto)
```

اگر «خود Telegram X» حفظ و موتور عوض شود، باید:

1. کل `app/src/main/java` (۵۲۴ هزار خط، ۱٬۱۱۲ فایل از جمله ۱۲۰ Controller) عیناً وارد پروژه شود.
2. کل گراف بیلد TGX (Java 25، SDK 37، NDK، ۱۸ submodule، JNI، تسک‌های تولید تم/زبان/ایموجی) بازسازی و سبز شود.
3. لایهٔ `Tdlib` (۱۳ هزار خط، ۶۷۷ نقطهٔ فراخوانی، ۱٬۸۲۳ کلاس TdApi) با معادل شاد جایگزین شود **بدون تغییر امضای هیچ Controller**؛ یعنی باید تمام ۱٬۸۲۳ کلاس TdApi و ۶۷۷ فراخوانی که در ۵۶۳ فایل پخش‌اند بازنویسی/شبیه‌سازی شوند تا کدهای UI کامپایل شوند.
4. در مقابل، API شاد (ایران‌ال‌ام‌اس v6) فقط این RPCها را دارد: `sendCode, signIn, registerDevice, getUserInfo, pingServer, getChats, getChatsFirstPage, getMessages, getChatUpdates, sendMessage, deleteMessages, editMessage, forwardMessage, sendReaction, uploadFile, sendFile, downloadFile, seenChats, deleteChatHistory, logout` — یعنی حدود **۲۰ متد** در برابر **۱٬۸۲۳ کلاس** و ۶۷۷ نقطهٔ فراخوانی.

نتیجهٔ مستقیم: پوشاندن کامل سطح TdApi با موتور شاد **از نظر ریاضی ناممکن** است؛ تقریباً همهٔ صفحه‌های TGX (Call, SecretChat, Stories, Forum Topics, Payments, Premium, Stars, Stickers, Passport, Wallet, ...) به TdApiهایی نیاز دارند که در شاد معادل ندارند. هر پیاده‌سازی صادقانه از «Telegram X واقعی + موتور شاد» باید یا:

- **الف)** سورس TGX را کامل بیاورد و لایهٔ Tdlib را «دوگانه» کند (شاد + TDlib غیرفعال برای نواحی بدون معادل) — که مستلزم وجود TDlib/NDK/Java25/SDK37 در بیلد است و قید «صفر ارتباط عملیاتی تلگرام» را نقض می‌کند؛ یا
- **ب)** سورس TGX را کامل بیاورد و ۱٬۸۲۳ کلاس TdApi را با stubهای بدون شبکه ساخت (۶۷۷ نقطه فراخوانی → جواب خالی)، و قابلیت‌های واقعی شاد را روی همان UI سوار کرد — پروژه‌ای بسیار بزرگ‌تر از یک دور کاری، با بیلد سنگین (NDK/جنی) و ریسک بسیار بالای سبز نشدن در CI.

برآورد صادقانه بر پایهٔ اندازه‌گیری بالا: **(الف) و (ب) هر دو چند صد ساعت کار و چند هزار تغییر فایلی هستند** و هیچ‌کدام در یک نسخه قابل تحویلِ کامپایل‌شده نیست.

## ۴. یافته مهم در مورد ظاهر: TGX روی Android از Compose استفاده نمی‌کند

`find app/src/main/java -name "*.kt"` = ۱۴ فایل (عمدتاً `build.gradle.kts`-سطح، `BaseApplication.kt`، چند helper). **تمام ۱۲۰ صفحه در TGX با Java + Viewهای سنتی (`ViewController`ها، `Theme`/`ColorId` تولیدشده، `CellLayout`، `SettingsAdapter`) نوشته شده‌اند.** بنابراین جایگزینی موتور به معنی «بازنویسی UI به Compose» نیست؛ سورس TGX همان‌جا Java می‌ماند.

## ۵. نکتهٔ عملی در مورد «پیوست تصاویر»

تصاویر مرجع پیوست‌شده در این محیط قابل دریافت نیستند؛ در `docs/TELEGRAM_X_UI_AUDIT.md` و نسخهٔ ۱.۱۰ فقط برداشت متنی از ساختار TGX ثبت شده است. هر تطبیق پیکسلی نیازمند دسترسی به فایل تصویر است.

## ۶. تصمیم پیشنهادی (باید توسط شما تأیید شود)

با اعداد بالا، دو مسیر واقع‌بینانه وجود دارد:

**مسیر ۱ — «Telegram X واقعی، موتور غیرفعال/بازنویسی‌شده» (دقیقاً طبق متن شما، سنگین):**
- انتقال کامل `TGX-Android/Telegram-X@ec7971c` به یک شاخهٔ جدید (مثلاً `tgx-native` روی همین مخزن، نسخه ۱.۱۰ دست‌نخورده).
- ساخت گراف بیلد با Java 25 + SDK 37 + NDK؛ اول با stub برای TdApi (۱٬۸۲۳ کلاس/۶۷۷ فراخوانی)، سپس نگاشت تدریجی به موتور شاد برای صفحات اصلی.
- حجم: هزاران فایل تغییر/افزوده؛ زمان: چند مرحله؛ ریسک بیلد: بالا.

**مسیر ۲ — «Telegram X واقعی در حد امکان، با درصد پوشش صادقانه» (پیشنهاد من):**
- همان انتقال کامل سورس TGX + بیلد واقعی (Java/SDK37/NDK) با لایهٔ TdApi-stub بدون شبکه، اما فقط صفحاتی که معادل شاد دارند کامل و فعال (Chats, Messages, Contacts, Settings, Profile, Folders, Search, Saved, Proxy مستقل) و بقیه صفحات صرفاً «غیرفعال صادقانه» (بدون داده، بدون شبکه).
- گزارش صریح درصد پوشش واقعی به‌ازای هر صفحه.

در هر دو مسیر، **قید «هیچ درخواست عملیاتی به سرور تلگرام»** حفظ می‌شود (هیچ TDlib/MTProto اجرا نمی‌شود).

## ۷. وضعیت واقعی امروز (برای صداقت گزارش)

| ادعا | وضعیت واقعی |
|---|---|
| کل سورس TGX به‌عنوان پایه UI | **انجام نشده** — نسخه ۱.۱۰ رابط Compose بازنویسی‌شدهٔ `tgx/` است (نه سورس TGX) |
| بازنویسی لایهٔ Tdlib با شاد | **انجام نشده** |
| انتقال موتور شاد ۱.۱۰ (تمام قابلیت‌های سالم) | **انجام شده** (همان موتور بدون بازنویسی در `shad/`, `accounts/`, `messaging/`, `data/`, `notifications/`) |
| بیلد Telegram X (Java25/SDK37/NDK) | **قابل اجرا در این محیط نیست** (ابزار بیلد محلی موجود نیست؛ CI فعلی JDK17/SDK34 است) |

## ۸. مسیرهای فنی که باید برای اجرای واقعی آماده شود (اگر مسیر ۱ یا ۲ تأیید شود)

1. شاخهٔ جدا (`tgx-native`) با import کامل سورس TGX در `third_party/telegram-x` یا در ریشه؛ نگه‌داشتن نسخهٔ ۱.۱۰ دست‌نخورده به‌عنوان مرجع (طبق بند ۱۴ دستور).
2. بازسازی بیلد TGX در GitHub Actions: Java 25 (Temurin)، SDK 37، NDK 30، Linux build-tools + CMake 3.22.1.
3. تولید ماژول `shad-td-bridge`: پیاده‌سازی معادل `tgx.td.*` که در صورت فراخوانی، به‌جای TDlib به `ShadService`های نسخه ۱.۱۰ وصل شود؛ هرچه معادل ندارد، نتیجهٔ خالی صادق برگرداند (بدون شبکه).
4. نگاشت ۵۶۳ فایل ارجاع‌دهنده به Tdlib/TdApi به معادل‌های شاد (می‌تواند تدریجی باشد؛ اول Chats/Messages/Contacts/Settings/Profile).
5. حذف هر باقیماندهٔ TDlib/MTProto/Firebase از گراف بیلد و اثبات صفر بودن درخواست شبکه به تلگرام (همراه با تست شبکه/گزارش `docs/DEPENDENCY_AUDIT.md`).
6. تست ۲۵ سناریو روی دستگاه واقعی با ≥۳ حساب شاد + ثبت شواهد.
