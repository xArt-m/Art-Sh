# طرح اجرایی انتقال واقعی Telegram X → xArt Sh (نسخه ۱.۱۱ / شاخهٔ `tgx-native`)

این سند **طرح** است، نه ادعای انجام. مبنا: `TGX-Android/Telegram-X@ec7971cf821afc81822eb6e1bfb8d2e668f44e8a` (۲۰۲۶-۱۲-۲۱)، نسخهٔ مرجع فعلی xArt Sh `1.10 (110)` روی `arena/f4ef1de4-art-sh` (`efdcc7f`). شمارش‌ها از `docs/TGX_NATIVE_AUDIT.md` می‌آید.

---

## ۰. خلاصهٔ اجرایی (بدون تعارف)

اگر «خود Telegram X» عیناً وارد شود، سه واقعیت غیرقابل‌اجتناب وجود دارد که هر طرحی باید با آن کنار بیاید:

1. **لایهٔ دادهٔ TGX (TDlib) ۱٬۸۲۳ کلاس TdApi دارد؛ شاد ۲۰ RPC دارد.** `Tdlib.java` ۱۳٬۰۴۹ خط است و ۵۶۳ فایل UI آن را صدا می‌زنند (۶۷۷ نقطهٔ `send(new TdApi.X)`). پس «حفظ سورس UI TGX بدون هیچ تغییری» تنها با فراهم‌کردن یک پیاده‌سازی کامل از `org.drinkless.tdlib` + `tgx.td.*` + `vkryl/*` ممکن است که **دقیقاً همان TDlib/MTProto است** و با قید «هیچ ارتباط عملیاتی با تلگرام» جمع نمی‌شود، یا با **stub کامل TdApi** ممکن است که تنها راه سازگار با قید شماست — اما آن stub باید ۱٬۸۲۳ کلاس را تولید/پیاده کند.
2. **TGX با Compose نوشته نشده است.** ۱۲۰ صفحه همه Java با Viewهای سنتی هستند (تنها ۱۴ فایل Kotlin در کل سورس). پس «انتقال UI» به معنی «امپورت فایل‌های Java + منابع + `ViewController`/`Theme`/`CellLayout`» است، نه بازنویسی Compose.
3. **بیلد TGX روی ابزارهای جدید است:** Gradle 9.9.4، AGP 9.5.3، Kotlin 2.5.0، Java toolchain **25**، `compileSdk/targetSdk 37`، build-tools 37.0.0، NDK 30.0.16248370، CMake 3.22.1، ۱۸ submodule خالی در clone فعلی و JNI سنگین (ffmpeg/vpx/webp/opus/tgcalls/...). بیلد فعلی xArt Sh (JDK17، SDK34، AGP 8.x) با آن ناسازگار است و باید گراف بیلد جدید ساخته شود.

**نتیجهٔ صریح:** دو گزینه واقعی وجود دارد و هر دو باید صریحاً انتخاب شوند:

- **گزینهٔ A «TGX کامل با TdApi-stub»**: کل سورس TGX منتقل می‌شود، TDlib بیلد نمی‌شود، `org.drinkless.tdlib`/`tgx.td.*` با stubهای بدون شبکهٔ تولیدشده جایگزین می‌شوند، سپس ۲۰ RPC شاد در زیرمجموعه‌ای از همان stubها زنده می‌شوند. حجم: ده‌ها هزار فایل، چند مرحلهٔ بیلد سنگین.
- **گزینهٔ B «TGX کامل با TdApi-stub + پوشش صادقانهٔ صفحات»**: همان A، اما فقط صفحاتی که معادل شاد دارند زنده و بقیه با پیام صریح «در شاد پشتیبانی نمی‌شود» غیرفعال می‌شوند.

در هر دو، باید قبل از هر ادعای موفقیت، این ۶ دروازه سبز شوند: `G1` بیلد Java/Compose سبز → `G2` بیلد JNI سبز یا حذف کامل JNI → `G3` ATTACH/RUN برنامه روی دستگاه → `G4` ورود واقعی شاد → `G5` ۲۵ سناریو با ۳ حساب → `G6` اثبات صفر درخواست تلگرام.

---

## ۱. تعیین قطعی: چه چیزی «موتور» است و چه چیزی «UI»

### ۱.۱ آنچه باید عیناً از TGX بیاید (بدون بازنویسی)

| گروه | مسیر در TGX | حجم |
|---|---|---|
| هستهٔ UI | `org/thunderdog/challegram/component/**`, `widget/**`, `theme/**` (تولیدشده از `.tgx-theme`), `ui/SettingsAdapter.java`, `ui/RecyclerViewController*` | چند صد فایل |
| ناوبری | `MainActivity.java`, `navigation/NavigationController.java`, `navigation/DrawerController.java`, `navigation/ViewController.java`, `navigation/HeaderView.java` | ~۶ هزار خط |
| صفحه‌های اصلی | `ui/ChatsController.java`, `ui/MessagesController.java`, `ui/InputView.java`, `ui/BubbleView.java` (در `component/user`), `ui/ContactsController.java`, `ui/ProfileController.java`, `ui/SettingsController.java`, `ui/EditProxyController.java`, `ui/EmojiListController.java`, `ui/ChatFolder*` | ~۳۰ هزار خط |
| منابع | `app/src/main/res/{layout,values,values-night,menu,drawable*,xml}`، `app/src/main/other/themes/*.tgx-theme`، فونت‌ها/ایموجی‌ها | — |
| تنظیمات بیلد TGX | `app/build.gradle.kts`، `buildSrc/**`، `properties.gradle.kts`، `version.properties`، `vkryl/**` (submodule)، `extension/{bridge,none}`، `stub/fingerprint` | — |

### ۱.۲ آنچه باید حذف یا جایگزین شود (قانون «صفر تلگرام عملیاتی»)

| مورد | تصمیم | دلیل |
|---|---|---|
| `tdlib/` (submodule) + `libtdjson.so` | **بیلد نمی‌شود؛ حذف** | TDlib/MTProto = موتور تلگرام |
| `tgcalls/` (؟) و بخش تماس در `jni/tgvoip` | حذف از بیلد (تماس در شاد API ندارد) | طبق دستور: قابلیت بدون معادل واقعی نباید نمایش داده شود |
| `app/jni` (ffmpeg/vpx/opus/webp/lz4/...) | **گام ۳**: ابتدا حذف از گراف بیلد تا `G3` سریع‌تر سبز شود؛ سپس در صورت لزوم فقط `image.c/emoji.cpp` (برای آواتار/ایموجی) بازگردانده شود | NDK 30 + CMake + ۱۸ submodule = بزرگ‌ترین ریسک بیلد |
| `org.thunderdog.challegram.telegram.Tdlib` / `TdlibManager` / `TdApi` | **جایگزینی با لایهٔ شاد** (`ShadTdlibBridge`) | این تنها مرز «موتور» در TGX است |
| Firebase/Google Play/Integrity/Recaptcha/Huawei | حذف (`extension:none`, بدون `google-services.json`) | وابستگی به سرورهای Google/تلگرام برای Push؛ اعلان‌ها با `NotificationHelper` شاد می‌آیند |
| `org.drinkless.tdlib.**` (کلاس‌های TdApi) | **تولید stub بدون شبکه** از روی خودِ ارجاع‌های سورس | لازم برای کامپایل ۵۶۳ فایل UI |
| `vkryl/td` (۴۹ import مثل `tgx.td.Td$...`, `tgx.td.Td$Cast`, `Td$Find`) | پیاده‌سازی سبک سمت Kotlin/Java (پاکت‌هایی که فقط داده را حمل می‌کنند) | اگر حذف شود صدها فایل UI تغییر می‌کنند (نقض «حفظ UI») |
| `vkryl/{android,core,leveldb,annotation}` | **باید امپورت شوند** (submodule اصلی TGX؛ بدون آن‌ها TGX کامپایل نمی‌شود) | بخشی از خود TGX هستند، نه موتور تلگرام |

### ۱.۳ ساختار ماژول پیشنهادی

```
Art-Sh/
├─ app/                          ← ← ← سورس و ریسورس TGX (همان بستهٔ org.thunderdog.challegram)
│  └─ src/main/java/org/thunderdog/challegram/**
├─ tgx-build/                    ← buildSrc و اسکریپت‌های بیلد TGX (Java 25 / SDK 37 / NDK 30)
├─ vkryl/{annotation,android,core,leveldb,td}   ← از submodule واقعی TGX
├─ shad-engine/                  ← ماژول جدید Android Library: کل موتور نسخه ۱.۱۰ (shad/, accounts/, messaging/, data/, security/, notifications/)
├─ shad-td-bridge/               ← ماژول جدید: `org.drinkless.tdlib.*` (stub تولیدشده) + `tgx.td.*` + `ShadTdlibBridge` که TdApi → ShadService نگاشت می‌کند
├─ legacy-1.10/                  ← کد و مستندات نسخه ۱.۱۰ دست‌نخورده (مرجع؛ طبق بند ۱۴ دستور)
└─ docs/                         ← اسناد فعلی + این طرح
```

نکتهٔ کلیدی: `shad-engine` نباید به Android UI وابسته باشد (فقط Room/OkHttp/Coroutines/Serialization/Security/Work). امروز همین‌طور است و فقط باید از `app/` به ماژول مستقل منتقل شود (مسیر بسته‌ها می‌تواند `com.xart.sh.manager.*` بماند یا به `ir.xart.shad.*` منتقل شود — انتقال بسته اختیاری و فقط برای زیبایی است، ولی تغییر import در ۱۲۰ فایل TGX لازم نیست چون TGX اصلاً به آن‌ها import ندارد).

---

## ۲. لایهٔ پل شاد (`shad-td-bridge`) — قلب کار

### ۲.۱ چرا stub لازم است

از شمارش `app/src/main/java`: **۱٬۸۲۳ کلاس متمایز `TdApi.*`** در ۵۶۳ فایل ارجاع داده می‌شوند و **۶۷۷ نقطهٔ فراخوانی** `send(new TdApi.X(...))` وجود دارد. برای کامپایل بدون TDlib، هر کلاس ارجاع‌شده باید وجود داشته باشد. راه‌حل: تولید خودکار stub از روی خود سورس:

```text
for each file:
  هر TdApi.X → پیدا کردن همهٔ usages:
    - new TdApi.X(...) با N آرگومان
    - field accessها (tdlib/chat/...، obj.chatId و ...)
    - instanceof، cast، switch روی type
  → تولید `public static final class X extends TdApi.Object {`
      public fields با همان نام و نوع‌های اساسی/مرجع (long, int, String, boolean, TdApi.Other, X[] ...)
      سازنده‌های لازم (همان تعداد/ترتیب که در فراخوانی‌ها دیده شده)
      متادیتای `constructorId` فقط به‌عنوان داده (بدون `native`)
}
```
خروجی: چند ده هزار خط Java تولیدشده که **هیچ متد native ندارد** (`org.drinkless.tdlib.Client` هم به‌صورت stub محلی: `send`/`sendSync` فقط صف/لاگ بدون شبکه). در نتیجه هیچ کد بومی و هیچ TDlib لازم نیست.

**ریسک‌ها و کنترل:**
- فیلدهای ناشناخته/تایپ‌های پیچیده (مثل `TdApi.Function` hierarchy) → تولید دومرحله‌ای: اول کلاس‌ها، بعد کامپایل و رفع خطاهای فیلد (چرخهٔ خودکار: کامپایل → استخراج خطا → افزودن فیلد → تکرار).
- `tgx.td.Td$...` (۴۹ import از `vkryl/td`) → باید یا `vkryl/td` واقعی امپورت شود (که به TDlib وابسته نیست، فقط helper است) یا معادل سبک ساخته شود. **پیشنهاد: امپورت واقعی `X-Core`/`X-Android`/`tdlib-utils` اگر بدون `libtdjson` قابل بیلد باشند؛ در غیر این صورت helperهای سبک.**
- کلاس‌های `TdApi.Object`/`TdApi.Function` و `Client` = ۳ کلاس اصلی که خودمان می‌نویسیم.

### ۲.۲ معماری اجرایی پل

```
TGX UI (Java, بدون تغییر)
   │  TdlibManager / Tdlib.* فراخوانی‌های TdApi
   ▼
ShadTdlibBridge (Java/Kotlin، در ماژول bridge)
   │  - نگاشت هر TdApi.X به فراخوانی ShadService (فقط ۲۰ RPC واقعی)
   │  - برای بقیه کلاس‌ها: «پاسخ خالی صادق» (بدون شبکه، بدون داده جعلی)
   │  - تبدیل Updateهای شاد → TdApi.Update* (UpdateNewMessage, UpdateChat..., UpdateConnectionState...)
   │  - تبدیل Chat/Message/User شاد → TdApi.Chat/Message/User با شناسه‌های عددی deterministic
   ▼
shad-engine (کد ۱.۱۰ دست‌نخورده: IranLmsShadClient/ShadService/AccountManager/MessagingRepository/...)
   ▼
Shad servers (shgetdcmess.iranlms.ir, shadmessenger*.iranlms.ir, ...)
```

### ۲.۳ نگاشت شناسه‌ها (مهم‌ترین تصمیم داده‌ای)

TGX روی `long`/`int53` حساب می‌کند، شاد روی GUID رشته‌ای (base64/hex) و `accountId:guid` عمل می‌کند. نگاشت پیشنهادی و پایدار:

- `chatId (long)` = `hash64(accountId + ":" + shadGuid)` با تضمین عدم برخورد در `ChatIdMap` (جدول پایدار SQLite: `chat_id_long ↔ chat_id_text`)، ذخیره در Room همان `shad-engine` تا پس از ری‌استارت پایدار بماند.
- `messageId (long)` = `hash64(accountId + ":" + shadMessageId)` با جدول نگاشت مشابه؛ برای پیام‌های محلی `local:<uuid>` از شناسهٔ منفی/بازهٔ اختصاصی استفاده شود (TGX هم برای پیام‌های در حال ارسال شناسهٔ موقت دارد).
- `userId (long)` = `hash64(senderGuid)`؛ `self userId` از `getUserInfo`.
- `TdApi.Chat.type` نگاشت: `shad.isGroup → ChatTypeSupergroup/BasicGroup`، `isChannel → ChatTypeSupergroup(isChannel)`، تک‌نفره → `ChatTypePrivate`.
- `TdApi.Message.sendingState` / `MessageSendState`: `SENDING→MessageSendingStatePending`, `SENT→MessageSendingStateSent?`, `FAILED→MessageSendingStateFailed` — و **Delivered/Read فقط اگر سرور واقعاً بدهد؛ در غیر این صورت هیچ `MessageRead` مصنوعی ساخته نمی‌شود** (قید صادقانه).
- «آواتار گرد» TGX از `AvatarView` با ایموجی/حرف اول می‌سازد؛ اگر شاد `avatarUrl` داد، همان تصویر از `downloadFile` واقعی بار می‌شود و اگر نداد، مثل خود TGX حرف اول/ایموجی.

### ۲.۴ چه صفحاتی «واقعاً زنده» می‌شوند (پوشش صادقانه)

از ممیزی `ui/*.java` (۹۴ کنترلر دارای ارجاع TdApi، همه با ≥۱ کلاس بی‌معادل شاد):

| صفحهٔ TGX | وضعیت پیشنهادی | TdApiهای زنده‌شده |
|---|---|---|
| ChatsController (صفحه اصلی) | **زنده** | `GetChats/LoadChats/GetChat`, `UpdateNewMessage`, `UpdateChatPosition`, `ToggleChatIsPinned`, `ToggleChatIsMarkedAsUnread`, `GetChatFolders` (روی `Archive` ۱.۱۰) |
| MessagesController + InputView + BubbleView (چت) | **زنده** (هستهٔ اصلی) | `GetChatHistory`, `GetMessage`, `SendMessage`, `EditMessageText`, `DeleteMessages`, `ForwardMessages`, `ViewMessages`, `SendChatAction` (اگر شاد typing بدهد؛ وگرنه خاموش) |
| ContactsController | **زنده** | `GetContacts`, `SearchContacts`, `GetUser`, `CreatePrivateChat` |
| ProfileController | **زنده (نسخهٔ محدود)** | `GetUser`, `GetUserFullInfo` (فقط فیلدهای واقعی شاد: نام، یوزرنیم، شماره، بیو در صورت وجود) |
| SettingsController + زیرصفحه‌ها | **زنده (بازاستفاده از ردیف‌های TGX برای گزینه‌های واقعی)** | حساب‌ها، اعلان‌ها، ظاهر، زبان، ذخیره‌سازی، تماس‌ها، درباره/GPLv3، Proxy مستقل، Quick Messages و متغیرها (صفحات اختصاصی xArt شاد داخل همان SettingsAdapter) |
| EditProxyController | **زنده با پیاده‌سازی مستقل** | Proxy SOCKS/HTTP واقعی برای OkHttp شاد (نه Proxy تلگرام) |
| ChatFolder* | **زنده (نگاشت به Archive ۱.۱۰)** | فیلتر «پوشه ۱/۲» موجود |
| EmojiListController | **جایگزین با Quick Messages** | طبق دستور قبلی: دکمهٔ ایموجی ← Quick Messages. اگر دکمه ایموجی TGX حفظ شود، Sticker/Emojiهای تلگرامی باید خالی/غیرفعال باشند تا داده جعلی نباشد |
| Login (PhoneController + PasswordController + CountryController) | **ورود واقعی شاد** (فرم TGX، موتور ۱.۱۰) | `SetAuthenticationPhoneNumber/CheckAuthenticationCode/CheckAuthenticationPassword/GetCountries/GetCountryCode` → `ShadService.sendCode/signIn` + فرم دو مرحله‌ای |
| CallController/CallListController/Story/SecretChat/ForumTopics/Payments/Premium/Stickers/Passport/Wallet... | **غیرفعال صادقانه** (پیام «در شاد پشتیبانی نمی‌شود» یا مخفی‌شدن ورودی‌ها مثل دکمه‌های تماس/استوری/پرمیوم) | هیچ TdApi زنده ندارند؛ stub پاسخ خالی می‌دهد |

**قاعدهٔ طلایی:** هر ورودی UI که به TdApi بی‌معادل وصل است، باید یا **مخفی** شود (مثل دکمه تماس) یا با پیام صریح **غیرفعال** بماند — هرگز با دادهٔ ساختگی پر نشود.

---

## ۳. مراحل اجرایی به ترتیب (با دروازهٔ بیلد در هر مرحله)

### مرحلهٔ ۰ — آماده‌سازی شاخه و مبنا (بدون حذف)
- شاخهٔ `tgx-native` از `arena/f4ef1de4-art-sh` (نسخه ۱.۱۰ دست‌نخورده در `legacy-1.10/` و در تاریخ git).
- افزودن `docs/TGX_NATIVE_AUDIT.md` و همین طرح (انجام شد روی شاخهٔ فعلی).
- **دروازه:** هیچ (فقط مستند).

### مرحلهٔ ۱ — بیلد TGX خالی از TDlib (سبز شدن UI بدون موتور)
1. امپورت `app/src/main/java/org/thunderdog/challegram/**`, `app/src/main/res/**`, `app/src/main/other/**` از TGX@ec7971c به `app/` (فقط UI و منابع؛ بدون `Tdlib` و بدون `tdlib/`).
2. امپورت `buildSrc`, `properties.gradle.kts`, `version.properties`, `vkryl/*` (submodule واقعی)، `extension/{bridge,none}`, `stub/fingerprint`.
3. حذف از گراف بیلد: `tdlib`, `tgcalls`, `app/jni` (externalNativeBuild)، Firebase/Google/HMS (`extension:none`).
4. تولید `shad-td-bridge`: `org.drinkless.tdlib.TdApi` (stubها) + `Client` بدون native + `tgx.td.*` helperها + `Tdlib`/`TdlibManager` سازگار با امضای فعلی TGX.
5. CI جدید: Java 25، Android SDK 37، build-tools 37.0.0، Gradle 9.9.4 (بدون NDK چون JNI حذف شده)، `assembleLatestDebug`.
- **دروازه `G1`:** کامپایل کامل Java TGX + منابع + تولید تم/زبان/ایموجی (`generateThemes`, `generateLangFunctions`, `generateEmojiSets`) سبز؛ **دروازه `G2`:** (در این مرحله N/A چون JNI حذف شده)؛ خروجی: APK که TgX باز می‌شود ولی صفحهٔ خالی/بدون حساب.

### مرحلهٔ ۲ — انتقال موتور شاد ۱.۱۰ به ماژول
1. `shad-engine/` = کپی کامل `shad/`, `accounts/`, `messaging/`, `data/`, `security/`, `notifications/`, `core/` (به‌جز UIها) + `build.gradle.kts` مستقل.
2. تست‌های واحد موجود (`testDebugUnitTest`) منتقل و سبز شوند.
- **دروازه:** `shad-engine:testDebugUnitTest` سبز؛ هیچ تغییر رفتاری در موتور.

### مرحلهٔ ۳ — پل زندهٔ شاد برای صفحه‌های اصلی
1. `ShadTdlibBridge`: پیاده‌سازی ۲۰ RPC شاد در پشت کلاس‌های TdApi معادل (جدول §۲.۴).
2. اتصال `TdlibManager`/`Tdlib` TGX به پل به‌جای TDlib (همان امضاها؛ تغییر حداقلی در بدنهٔ `Tdlib.java`).
3. ورود واقعی شاد: `PhoneController`/`PasswordController` → `AccountManager.requestCode/verifyCode`؛ افزودن حساب‌های متعدد → `TdlibManager` چندحسابی → `AccountManager` چند حساب؛ سوئیچ حساب از منوی کناری TGX.
4. Chats/Messages/Contacts/Profile/Settings/Folders/SavedMessages واقعی؛ Quick Messages + متغیرها + شماره‌ها (صفحات اختصاصی داخل SettingsAdapter TGX).
5. اعلان‌ها: `NotificationHelper` شاد (بدون Firebase) + `SyncWorker` + `xartsh://` deep link؛ به‌جای `NotificationController` تلگرامی.
- **دروازه `G3`:** نصب APK روی دستگاه/امولاتور و باز شدن TGX بدون کرش؛ **`G4`:** ورود واقعی با یک حساب شاد.

### مرحلهٔ ۴ — پاک‌سازی و اثبات
1. حذف هر کد/گراف/مجوز/سرویس مربوط به تلگرام از بیلد نهایی؛ `docs/DEPENDENCY_AUDIT.md` را با grep جدید به‌روز کن (صفر endpoint، صفر SDK، صفر `.so` موتور تلگرام).
2. GPLv3: `LICENSE` فعلی + `THIRDPARTY.md` را کامل کن (متن TGX GPLv3 و کتابخانه‌های `vkryl/*`, `X-Core`…، حذف TDlib/VoIP).
3. **`G5`:** ۲۵ سناریوی دستگاه واقعی با ۳ حساب + جدول شواهد؛ **`G6`:** مانیتور شبکه (Charles/mitm) یا grep + تست خاموشی سرور تلگرام.
4. APK نهایی + گزارش ۱۱ بندی.

---

## ۴. تخمین حجم و ریسک (بر پایهٔ شمارش، نه حدس)

| مورد | اندازه |
|---|---|
| فایل‌های Java/Kt TGX امپورت‌شده | ۱٬۱۱۲ فایل، ۵۲۴٬۶۲۶ خط |
| کلاس‌های TdApi stub تولیدی | ۱٬۸۲۳ کلاس (تولید خودکار؛ چند ده هزار خط) |
| نقاط فراخوانی TdApi که باید stub-hit یا زنده شوند | ۶۷۷ نقطه در ۵۶۳ فایل (فقط بخش زنده دستی: ~۴۰–۶۰ نقطه برای ۲۰ RPC) |
| پیاده‌سازی `vkryl/td` (۴۹ import) | یا امپورت واقعی (پیشنهاد) یا ~۴۹ helper |
| ریسک اصلی ۱ | `org.drinkless.tdlib` stub-generation: ناشناخته‌بودن فیلد/سازنده‌ها → چرخهٔ کامپایل-خطا-تولید |
| ریسک اصلی ۲ | `Tdlib.java` (۱۳ هزار خط) و `TdlibManager` به APIهای TDlib خیلی عمیق وابسته‌اند؛ نگاشت کامل آن‌ها بزرگ‌ترین بخش دستی است |
| ریسک اصلی ۳ | حذف JNI: بعضی مسیرها (`image.c`, `emoji.cpp`, `views.c`) ممکن است در `Tdlib`/`ChatsController` فراخوانی شوند → باید در مرحلهٔ ۱ استخراج و stub شوند |
| ریسک اصلی ۴ | ابزار بیلد (Java 25/SDK 37/AGP 9.5.3) روی GitHub Actions `ubuntu-latest` قابل تهیه است ولی AGP 9.x/Kotlin 2.5 ممکن است نیاز به تغییرات کوچک در اسکریپت باشد |
| برآورد زمانی | مرحلهٔ ۱: چند دور CI (بیلد سنگین‌تر از یک اپ Compose معمولی)؛ مرحلهٔ ۳: بخش اصلی کار دستی |

---

## ۵. فایل‌های فعلی xArt Sh و سرنوشت آن‌ها در نسخهٔ ۱.۱۱

| مسیر فعلی | سرنوشت |
|---|---|
| `app/src/main/java/com/xart/sh/manager/shad/**`, `accounts/**`, `messaging/**`, `data/**`, `security/**`, `notifications/**`, `core/**` | **انتقال عیناً** به ماژول `shad-engine` (هیچ بازنویسی) |
| `app/src/main/java/com/xart/sh/manager/tgx/**` (رابط Compose نسخه ۱.۱۰) | **بازنشسته**؛ در `legacy-1.10/` نگه داشته می‌شود (نه در بیلد ۱.۱۱) |
| `ui/screens/*`, `ui/components/*`, `ui/theme/*` نسخهٔ ۱.۱۰ | همان: بازنشسته در `legacy-1.10/` |
| `MainActivity.kt`, `XArtApp.kt` نسخهٔ ۱.۱۰ | با `BaseApplication.kt`/`MainActivity.java` گوگل TGX جایگزین می‌شوند؛ پیکربندی `AppContainer` در یک `Initializer`/Application جدید نگه داشته می‌شود |
| `app/src/main/res/values/strings.xml` فعلی | حذف؛ `strings.xml` TGX + رشته‌های فارسی اضافه‌شده در `values-fa` جدید (GPLv3 اجازه می‌دهد؛ نام اپ «xArt Sh») |
| `LICENSE`, `THIRDPARTY.md`, `docs/*` | نگه‌داری و به‌روزرسانی |

---

## ۶. تصمیم‌هایی که فقط کاربر باید بگیرد (قبل از شروع کدنویسی)

1. **گزینهٔ A یا B** (TGX کامل با صفحات زندهٔ محدود در برابر پوشش کامل‌تر).
2. **آیا `tgcalls`/VoIP و JNI می‌توانند حذف شوند؟** (پیشنهاد: بله، چون شاد API تماس ندارد و قید صفر تلگرام).
3. **آیا `vkryl/td` واقعی امپورت شود** (پیشنهاد بله؛ بخشی از خود TGX و بدون TDlib قابل بیلد است) یا helperهای سبک؟
4. **آیا نام بسته/اپ `org.thunderdog.challegram` بماند یا `com.xart.sh.manager`؟** (پیشنهاد: `applicationId` = `com.xart.sh.manager`، ولی پکیج‌های داخلی TGX دست‌نخورده تا هزاران import تغییر نکند. `SHA` و امضای نصب: نسخهٔ ۱.۱۰ با `com.xart.sh.manager.debug` امضا شده؛ تغییر `applicationId`/امضا باعث نصب موازی می‌شود و باید در گزارش نصب ذکر شود.)
5. **ترتیب اولویت صفحه‌ها** برای زنده‌سازی: پیشنهاد `Login → Chats → Messages → Contacts → Settings → Profile → Saved/Folders/QuickMessages/Proxy`.

---

## ۷. وضعیت صادقانه کنونی (بدون تعارف)

- هیچ‌کدام از مراحل §۳ انجام نشده‌اند؛ این سند فقط طرح است.
- نسخهٔ ۱.۱۰ روی شاخهٔ `arena/f4ef1de4-art-sh` دست‌نخورده و قابل بیلد است (Release `v1.10`, APK `app-debug.apk`, build 77).
- تنها کار جدید این دور: ممیزی واقعی سورس TGX (`docs/TGX_NATIVE_AUDIT.md`) و این طرح.
- هیچ ادعایی دربارهٔ «Telegram X به‌عنوان رابط اصلی» تا اجرای مرحله‌های ۱ و ۳ و سبز شدن G1–G6 مجاز نیست.

---

## ۸. گزارش مرحلهٔ ۱ — نتیجهٔ اولین کامپایل موفق (G1)

**تاریخ:** ۲۰۲۶-۱۲-۳۰ · **شاخه:** `arena/f4ef1de4-art-sh` · **کامیت سبز:** `e33ec8f` · **اجرای CI:** `52760241472` (`success`)

دستور CI: `./gradlew :tdlib:compileDebugJavaWithJavac` و سپس `./gradlew :app:compileLatestDebugJavaWithJavac` روی `ubuntu-latest` با JDK 25 (temurin)، Android SDK 37 و build-tools 37.0.0. نتیجه: **هر دو وظیفه بدون خطا تمام شدند** (G1: رابط اصلی Telegram X بدون وابستگی عملیاتی به TDLib کامپایل می‌شود).

### ۸.۱ فایل‌های تغییریافته/افزوده‌شده در مرحلهٔ ۱ (نسبت به `7c8cabe`)

**افزوده‌شده — رابط واقعی Telegram X (GPL-3.0، بدون تغییر معنایی):**
- `app/src/main/java/org/thunderdog/challegram/**` (چند هزار فایل Java/Kotlin)، `app/src/main/java/org/drinkmore/Tracer.java`
- `app/src/main/kotlin/tgx/**`
- `app/src/main/res/**` (۸۲۲ فایل)، `app/src/main/other/**`، `app/src/main/assets/**`
- مجموعه‌سورس‌های افزونهٔ TGX: `app/src/{google,latestRelease,nopRelease,qrsRelease,onlyLegacy,onlyLollipop,preMarshmallow,preNougat,prePie,sinceLollipop,sinceMarshmallow,sinceMarshmallowPreQ,sinceNougat,sinceOreo,sincePie,sinceQ}/**`
- `app/{multidex-rules.pro,proguard-rules.pro,proguard-shrink-only.pro,proguard-r8-bug-android-4.x-workaround.pro,proguard-hms.pro,lint-baseline.xml,google-services.json,agconnect-services.json,.gitignore}`
- زیرساخت بیلد TGX: `build.gradle.kts`، `settings.gradle.kts`، `gradle.properties`، `properties.gradle.kts`، `version.properties`، `lint.xml`، `spellchecker.dic`، `local.properties.sample`، `gradlew`، `gradlew.bat`، `gradle/**`، `buildSrc/**`، `extension/**`، `stub/fingerprint/**`، `vkryl/{annotation,core,android,td,leveldb}/**`، `tgcalls/**` (فقط به‌عنوان مرجع؛ در بیلد نیست)

**افزوده‌شده — کد xArt Sh 1.11:**
- `tdlib/` ماژول جدید (`org.drinkless.tdlib`): `TdApi.java` با همان ۱٬۸۲۳ کلاس TdApi ولی **بدون هیچ متد native** (تنها دو متد native `toString()` با `getSimpleName()` جایگزین شد)، و `Client.java` بازنویسی‌شده (بدون native، بدون شبکه) که هر درخواست را به یک `Client.Dispatcher` قابل‌نصب می‌دهد و در نبودِ هندلر، خطای `TdApi.Error(501, "Not supported by Shad engine: …")` برمی‌گرداند — هیچ پاسخ موفق جعلی ساخته نمی‌شود.
- `shad-engine/` ماژول جدید = **کل موتور واقعی نسخهٔ ۱.۱۰** (۱۸ فایل، بدون بازنویسی): `shad/**` (`IranLmsShadClient`, `ShadCrypto`, `ShadKeyDerivation`, `ShadTransport`, `ShadService`, `ShadModels`, `ShadErrors`)، `accounts/AccountManager.kt`، `messaging/MessagingRepository.kt`، `data/{AppDatabase,Models}.kt`، `security/{SecureStore,TwoStepVault}.kt`، `core/{DigitNormalizer,PhoneDetector,PreferencesStore,Result,TelegramThemeParser,OpenChatTracker}.kt` + دو فایل جدید `shad/ShadEngineContainer.kt` (همان سیم‌کشی `XArtApp.container` نسخهٔ ۱.۱۰) و `ShadSyncWorker` (همان `SyncWorker` نسخهٔ ۱.۱۰).
  - تنها تغییر در موتور: `MessagingRepository` به‌جای ارجاع مستقیم به `NotificationHelper`/`MainActivity` از یک اینترفیس `ChatNotifier` استفاده می‌کند که در `app/.../challegram/shad/NotificationHelper.kt` پیاده شده؛ `PreferencesStore.theme` از enum کامپوز ۱.۱۰ به `String` تبدیل شد (رابط کاربری حالا Telegram X است).
- `vkryl/leveldb/src/main/java/me/vkryl/leveldb/NativeBridge.java`: جایگزین **تمام‌جاوا** برای `db_jni.cpp` با همان امضا و **همان کدگذاری باینری مقادیر** (اعداد little-endian، رشته‌ها UTF-16LE، آرایه‌ها با طول int32) روی یک `TreeMap` پایدار در فایل خصوصی برنامه؛ `leveldbjni.so` دیگر ساخته/بارگذاری نمی‌شود.
- `app/src/main/java/org/thunderdog/challegram/shad/NotificationHelper.kt`: پل اعلان‌های شاد در سمت اپ (بدون intent به اکتیویتی ناموجود؛ اتصال «تب کردن اعلان → صفحهٔ چت» در گام ۱۳).
- `.github/workflows/android.yml`: بازنویسی برای گراف TGX (JDK 25، SDK 37، `local.properties` با `app.id=com.xart.sh.manager`، `app.name=xArt Sh`، `tgx.extension=none`)؛ گیت G1.

**حذف‌شده (رابط Compose نسخهٔ ۱.۱۰ از بیلد ۱.۱۱ بیرون رفت؛ در تگ `v1.10` و گیت تاریخچه کامل است):**
- `app/src/main/java/com/xart/sh/manager/ui/**`، `app/src/main/java/com/xart/sh/manager/tgx/**`، `MainActivity.kt`، `XArtApp.kt`، `app/src/test/**`، `app/src/androidTest/**`، `res`های نسخهٔ ۱.۱۰، `app/build.gradle.kts` نسخهٔ ۱.۱۰، `settings.gradle.kts` نسخهٔ ۱.۱۰،ワークフロー قدیمی.

**ویرایش‌شده — حذف وابستگی‌های بومی/TDLib از گراف بیلد (`app/build.gradle.kts`، `settings.gradle.kts`، `gradle.properties`، `vkryl/leveldb/build.gradle.kts`، `gradle/libs.versions.toml`):**
- حذف کامل `externalNativeBuild` (CMake/NDK)، `patchJetpackMedia`, `patchOpus`, `generateOpusDnnWeights`, `deflatePrismaGrammars`, `buildLibvpx*`, `buildTlottie*`, `buildFfmpeg*`, `ValidateNativeBuildTask`, `nasm`/`msys2` probing، `validateGitSetup` (LFS `.so`)، شاخهٔ `tdlib/source/td/CMakeLists.txt` و `tdlib/version.txt`.
- حذف ماژول `:tgcalls` (VoIP؛ شاد API تماس ندارد)، حذف `:vkryl:leveldb` از حالت بومی (اکنون با پل جاوا)، `:extension:none` حفظ شد (پل محلی پوش TGX؛ بدون Firebase/HMS در زمان اجرا).
- `gradle.properties`: `org.gradle.configuration-cache=false`، `isolated-projects=false`، حافظه 4G (به‌دلیل خطاهای سازگاری با پروژه‌های ایزوله روی این گراف).
- `vkryl/leveldb/build.gradle.kts`: بدون `externalNativeBuild`.
- `N.java`: `init()`/`setupLibraries()` دیگر هیچ کتابخانهٔ native بار نمی‌کنند (بدون `System.loadLibrary`)؛ `NLoader.kt` در `sinceMarshmallow` و `preMarshmallow` هم بدون بارگذاری کتابخانه.
- `app/src/main/kotlin/tgx/player/{VideoDecoderOption,VideoDecoders}.kt` و `tgx/td/data/HlsVideo.kt`: حذف استفاده از `VpxLibrary` (فقط در افزونهٔ پچ‌شدهٔ media3 وجود داشت) → رمزگشای VP9 فقط پلتفرمی.
- `app/src/sinceLollipop/kotlin/tgx/flavor/ModernFlavor.kt`: `initializeWebRTC()` بی‌اثر شد و import `org.webrtc.ContextUtils` حذف شد (WebRTC بسته‌بندی نمی‌شود).

### ۸.۲ وضعیت وابستگی‌ها پس از اولین کامپایل موفق

| مؤلفه | وضعیت | یادداشت |
|---|---|---|
| `:tdlib` (org.drinkless.tdlib) | کامپایل‌شده، `TdApi` کامل، `Client` غیرشبکه‌ای | ۰ متد native، ۰ `.so`؛ فقط سطح API برای کامپایل رابط TGX |
| `:vkryl:leveldb` | کامپایل‌شده، `NativeBridge` جاوا | بدون `leveldbjni.so`؛ همان کدگذاری داده |
| `:vkryl:{core,android,td}` | دست‌نخورده از TGX | `vkryl/td` فقط helperهای Kotlin/TdApi (بدون اتصال سرور) — G2 آن را مستند می‌کند |
| `:extension:none` | دست‌نخورده | پل پوش محلی؛ HMS فقط با `tgx.extension=hms` |
| `:tgcalls` | **از بیلد خارج** | VoIP غیرفعال (شاد API تماس ندارد) |
| کتابخانه‌های native (`tdjni`, `tgxjni`, `cryptox`, `sslx`, `leveldbjni`, `tgcallsjni`, `libvpx`, `libopus`, `libffmpeg`) | **ساخته و بارگذاری نمی‌شوند** | G2: ممیزی هر کتابخانه جداگانه ثبت می‌شود |
| پچ `thirdparty/androidx-media` | **در دسترس نیست** (ساب‌ماژول خالی) | رسانهٔ رسمی `androidx.media3` استفاده می‌شود؛ رمزگشاهای افزونه در دسترس نیستند |
| Firebase/Google services | بدون فایل کلید واقعی | `hasFirebaseMessaging=false`؛ اعلان‌ها از مسیر شاد (گام ۱۳) |
| `gradle/libs.versions.toml` | افزوده‌شده aliasهای `kotlin-android` و `kotlin-serialization` | برای `:shad-engine` استفاده نشد (`kotlin-android` با AGP 9 ناسازگار بود → Kotlin درون‌ساخت AGP) |

### ۸.۳ کارهای باقی‌ماندهٔ صادقانه (هنوز انجام نشده)

1. **G1 فقط کامپایل است، نه اجرا.** اجرای واقعی روی دستگاه (G3) هنوز انجام نشده؛ `MainActivity.java`/`BaseApplication.kt` گوگل TGX هنوز به `ShadEngineContainer` وصل نشده‌اند و رابط فعلی هنگام اجرا با `TdApi.Error(501)` روبرو می‌شود (یعنی هنوز هیچ صفحهٔ فعالی وجود ندارد).
2. **Shad Adapter (گام‌های ۲–۳ طرح)** نوشته نشده: نگاشت ۲۰ RPC شاد روی درخواست‌های TdApi در `Client.Dispatcher`.
3. **`TdlibOptions` (۸۷۵ خط)** و بخش زیادی از `tgx/td/client/**` گزینه‌های TDlib را به `TdApi.SetOption` می‌فرستند؛ در گام آداپتور باید یا به تنظیمات محلی شاد نگاشت شوند یا صریحاً غیرفعال شوند.
4. **دارایی‌های native محور** (رمزگشای GIF/Lottie/WebM، `image.c` blur/pin، emoji suggestions، syntax highlight، WebP) با `N.*` native غیرفعال‌اند؛ اگر صفحه‌ای فعال به آن‌ها نیاز دارد باید در G2/G3 تصمیم‌گیری شود (طبق قید کاربر: قابلیت اصلی شاد قربانی نشود).
5. **بازبینی کدهای مردهٔ TGX** که به سرورهای تلگرام اشاره می‌کنند (مثل `t.me/…`، `telegram.org`, `Test.java`, `ChangeLogList`) — در G6 باید اثبات شود در مسیر اجرایی هیچ درخواستی به سرورهای تلگرام نمی‌رود؛ فعلاً `Client` و TDLib عملیاتی وجود ندارد.

---

## ۹. گزارش مرحلهٔ ۲ — آداپتور شاد روی موتور واقعی

**تاریخ:** ۲۰۲۶-۱۲-۳۰ · **شاخه:** `arena/f4ef1de4-art-sh` · **کامیت‌های کلیدی:** `edd1bb7` (سیم‌کشی)، `9c28a69` (رفع خطاهای کامپایل)، `9be6042` (CI ریزورس/مانیفست)، `5c3e908` (مستند `docs/SHAD_ADAPTER.md`)، `cfa7e0c`/`dae30af`/`df41a12` (وضعیت احراز هویت، زبان، قفل پیوند)

### ۹.۱ چه چیزی اکنون واقعاً وصل است

- `org.drinkless.tdlib.Client` دیگر یک stub بی‌اثر نیست: یک نخ کارگر واحد «TDLib thread»، صف درخواست، مسیر `execute()` محلی و `deliverUpdate()` دارد؛ هر درخواست به `Client.Dispatcher` می‌رسد و در نبود هندلر `TdApi.Error(501, …)` برمی‌گردد.
- `ShadBootstrap.install()` در `BaseApplication.onCreate()` (بعد از `AppContext.init`) موتور واقعی را می‌سازد (`ShadEngineContainer.init`)، `ShadAdapter` را به‌عنوان dispatcher نصب می‌کند و `ShadSyncWorker` را زمان‌بندی می‌کند.
- `ShadAdapter` + `ShadSlot`: ماشین حالت احراز هویت (`WaitPhoneNumber` → `WaitCode` → (`WaitPassword`) → `Ready` / `LoggingOut` → `Closed`) روی `AccountManager.requestCode/verifyCode/removeAccount` واقعی؛ `UpdateAuthorizationState` بلافاصله بعد از `SetTdlibParameters` **push** می‌شود (تلگرام X هرگز `GetAuthorizationState` را صدا نمی‌زند).
- پیوند حساب: شاخص حساب TGX از `SetTdlibParameters.databaseDirectory` (`…/tdlib` = ۰، `…/tdlib<N>` = N) استخراج و به N-اُمین حساب شاد (ترتیب `createdAt`) متصل می‌شود؛ حساب تازه‌وارد‌شده صریحاً bind می‌شود؛ `LogOut` حساب شاد را حذف می‌کند.
- جدول کامل درخواست‌ها و صداقت هر پاسخ در `docs/SHAD_ADAPTER.md` (§۵) ثبت شد: REAL / LOCAL / EMPTY / 404 / 501.
- ارسال پیام: پاسخ فوری «پیام در حال ارسال» (Pending) و سپس `UpdateMessageSendSucceeded` فقط بعد از دریافت شناسهٔ واقعی سرور یا `UpdateMessageSendFailed` با متن خطای خود شاد.
- تاریخچه: پنجرهٔ ۱۰۰ پیام آخر که واقعاً از سرور گرفته شده؛ `onlyLocal=true` فقط از همان پنجره پاسخ می‌دهد (و در نبود آن خالی، تا TGX با `onlyLocal=false` دوباره بپرسد)؛ `totalCount` اندازهٔ صفحهٔ برگشتی است.
- فایل: `DownloadFile` با `downloadFile` واقعی شاد، نوشتن در کش برنامه و `UpdateFile`؛ `UpdateDeleteMessages`/`UpdateMessageContent`/`UpdateChatReadInbox` فقط بعد از تأیید سرور.
- مانیفست: نسخهٔ ۴۵۲ خطی مشتق از TGX (`BaseApplication`، `@mipmap/app_launcher`، `@string/AppName`، سرویس‌ها/گیرنده‌ها/پروایدرهای TGX) بدون هیچ میزبان تلگرامی (`t.me`/`tx.me`/`telegram.me`/`telegram.dog`)، بدون کلید Maps و با توضیح بازنویسی‌شدهٔ FGS.
- CI: علاوه بر کامپایل، `:app:processLatestDebugResources` و `:app:processLatestDebugMainManifest` هم اجرا می‌شوند تا خطای مانیفست/ریسورس (که کامپایل‌تنها هرگز نمی‌دید) بیلد را بشکند.

### ۹.۱.۱ ساخت واقعی APK در CI

از کامیت `d1e37e4`، ورک‌فلو علاوه بر کامپایل، `:app:assembleLatestDebug` را هم اجرا می‌کند و APK ساخته‌شده را با نام `xArt-Sh-1.11-debug` به‌عنوان آرتیفکت همان اجرا آپلود می‌کند (اجرای `52809787336`، حجم ~۱۲۰ مگابایت — debug و غیرکوچک‌شده). با `workflow_dispatch` و تیک `publish_release` همان APK به‌عنوان دارایی Release با تگ `v1.11-build-<run>` منتشر می‌شود. نصب/اجرای واقعی روی دستگاه همچنان انجام نشده است.

### ۹.۲ آنچه هنوز صادقانه باز است

1. **تست اجرای واقعی روی دستگاه با ۳ حساب شاد انجام نشده** (این محیط دستگاه اندروید و دسترسی به سرورهای شاد ندارد). تنها سطح اثبات‌شده: کامپایل + اعتبارسنجی مانیفست/ریسورس در GitHub Actions. پروتکل دقیق: `docs/ACCEPTANCE_TEST.md`.
2. **بدون کانال realtime:** پروتکل شاد درخواست/پاسخ است؛ پیام تازه با `ShadSyncWorker` (۱۵ دقیقه) و هنگام باز کردن گفتگو دیده می‌شود.
3. **تیک تحویل/خواندن برای پیام‌های ارسالی وجود ندارد** (شاد چنین نشانگری برنمی‌گرداند و ساخته نمی‌شود).
4. **عمق تاریخچه** محدود به پنجرهٔ برگشتی `getMessages` است (شاد cursor «قدیمی‌تر از پیام X» ندارد).
5. **`GetChatMessageCount`** اندازهٔ پنجرهٔ بارگذاری‌شده است، نه شمار کل واقعی.
6. **رسانه‌ها** همه به‌صورت حباب سند با نام/MIME/حجم واقعی و بایت‌های واقعی نمایش داده می‌شوند؛ خط لولهٔ تصویر بندانگشتی و آواتار گفتگو هنوز سیم‌کشی نشده.
7. **قابلیت‌های اختصاصی تلگرام** (پوشه‌ها، سنجاق، نام‌کاربری عمومی، لغو دانلود، چت مخفی، تماس، ربات، نظرسنجی، استوری، موضوع گفتگو، واکنش، ترجمه، پرداخت و …) با `TdApi.Error(501/404)` پاسخ می‌گیرند — هیچ `Ok` جعلی نیست.


---

## ۱۰. گزارش رفع اشکال «اپ باز نمی‌شود» (build 114)

**علت واقعی:** هیچ کتابخانهٔ native در بیلد نیست (بدون `tgxjni`/`tgcallsjni`)، ولی سه کلاس هنوز متد `native` داشتند و اولین فراخوانی‌شان در مسیر راه‌اندازی اتفاق می‌افتاد:

1. `Log.java` — ۱۰ متد `native` (لاگر C++). `Settings.instance()` → `Log.load(pmc)` → `setLogLevelImpl(level)` **در `AppState.initApplication()` داخل `Application.onCreate`** اجرا می‌شود → `UnsatisfiedLinkError` → بسته‌شدن فوری اپ.
2. `N.java` — ۶۳ متد `native` (GIF/Lottie/WebP/Opus/emoji/syntax/blur/…) که هرکدام در مسیرهای تصویر/صدا/املاکولاسیون صدا زده می‌شدند.
3. `voip/TgCallsController.java` — ۱۱ متد `native` (tgcalls).

**اصلاح (`701a3ff`):**
- `Log.java`: هر ۱۰ متد با پیاده‌سازی جاوا جایگزین شد (نوشتن واقعی لاگ در `files/logs/xart-sh.log`، نام‌های tag از ثابت‌های جاوا، ضبط لاگ در حافظه و نوشتن در فایل هنگام `endCapture`).
- `N.java`: هر ۶۳ متد با پیاده‌سازی جاوا جایگزین شد؛ آنچه واقعاً در جاوا ممکن است واقعاً کار می‌کند (`blurBitmap` نرم‌افزاری، `iimg`، `readlink`، `toHexString`) و آنچه به C++ نیاز دارد صادقانه «در دسترس نیست» برمی‌گرداند (نه `UnsatisfiedLinkError`، نه دادهٔ جعلی): GIF/Lottie/WebM = شناسهٔ ۰، Opus = خطا، ایموجی‌پیشنهادی = null، syntax = null.
- `TgCallsController`: `newInstance()` = ۰ و بقیه no-op (VoIP در شاد وجود ندارد).
- `ShadBootstrap` (`03ed6e4`): خطای ساخت موتور شاد در `Application.onCreate` دیگر اپ را نمی‌کشد؛ لاگ می‌شود و درخواست‌های شاد ۵۰۱/۵۰۳ صادقانه پاسخ می‌گیرند.

**وضعیت تأیید:** `grep` نشان می‌دهد **صفر** متد `native` و **صفر** `System.loadLibrary` در کل `app/src`, `vkryl`, `extension` باقی مانده. CI روی `701a3ff` (اجرای `52819105208`) و `03ed6e4` (اجرای `52821467990`) هر دو `success` و APK منتشرشده در `v1.11-build-114` شامل همین اصلاح است.

---

## ۱۱. گزارش رفع اشکال «اپ باز نمی‌شود» — لایهٔ دوم (build 121)

پس از حذف JNI (بخش ۱۰) اپ **باز هم** بلافاصله بسته می‌شد. این بار علت یک **ترتیب اشتباه در راه‌اندازی** بود، نه کد native.

### ۱۱.۱ زنجیرهٔ دقیق (قبل از اصلاح)

```
BaseApplication.onCreate()                       [BaseApplication.kt:63]
 ├─ AppContext.init(applicationContext)         [AppContext.kt:22]
 │   └─ initApplication() → initApplicationImpl()   [AppState.kt:39]
 │       ├─ Settings.instance()                     [AppState.kt:51]
 │       │   └─ new Settings() → applyLogSettings(true)   [Settings.java:928]
 │       │       └─ Client.execute(new TdApi.SetLogStream(...))   [Settings.java:780]
 │       │           └─ dispatcher == null  ← ShadAdapter هنوز نصب نشده!
 │       │           └─ throws Client.ExecutionException(501)
 │       │       └─ catch → Tracer.onTdlibFatalError(...)  [Settings.java:783]
 │       │           └─ Tracer.onFatalError(..., TDLIB_HANDLER_ERROR)  [Tracer.java:154]
 │       │               └─ throwErrorOnAnotherThread()  [Tracer.java:43]
 │       │                   └─ throwError(); System.exit(1)      [Tracer.java:45]
 │       └─ TdlibManager.instance()                 [AppState.kt:89]
 │           └─ ClientHolder.init() → client.send(SetTdlibParameters)
 │               └─ پاسخ Error → Tracer.onTdlibFatalError → System.exit(1)  [Tdlib.java:344]
 └─ ShadBootstrap.install(applicationContext)    [BaseApplication.kt:68]  ← خیلی دیر
```

نتیجه: **APK نصب می‌شد و اپ بلافاصله بعد از اجرا بسته می‌شد** (exit code 1، بدون دیالوگ کرش).

### ۱۱.۲ اصلاح

| فایل | تغییر |
|---|---|
| `BaseApplication.kt` | `ShadBootstrap.install(applicationContext)` **قبل از** `AppContext.init(applicationContext)` |
| `tdlib/.../Client.java` | `execute()` وقتی dispatcher نصب نیست: درخواست‌های صرفاً محلی لاگر TDLib (`SetLogStream`, `SetLogVerbosityLevel`, `SetLogTagVerbosityLevel`, `AddLogMessage`, `GetLogTags`, `GetLogVerbosityLevel`, `GetLogTagVerbosityLevel`) پاسخ محلی واقعی می‌گیرند؛ بقیه همچنان `Error(501)` صادقانه |
| `shad/ShadAdapter.kt` | `dispatchSync`: افزودن `GetLogTagVerbosityLevel`؛ `install()` پذیرش container تهی |
| `shad/ShadBootstrap.kt` | نصب آداپتور حتی وقتی موتور شاد بالا نیامد (پاسخ درست `503`) |
| `unsorted/Settings.java` | خطای `SetLogStream` دیگر کشنده نیست؛ فقط لاگ و ثبت می‌شود |
| `telegram/Tdlib.java` | `SetTdlibParameters` ردشده و استثنای داخل callback درخواست، ثبت می‌شوند نه `System.exit(1)`؛ پس از ردشدن handshake یک `GetAuthorizationState` هم زده می‌شود تا UI صفحهٔ «وارد نشده» نشان دهد نه صفحهٔ خالی |
| `unsorted/AppState.kt` | ثبت استدلال‌ها و استثنای واقعی قبل از `Tracer.onLaunchError` |
| `unsorted/StartupCrashLogger.kt` (جدید) | اولین دستور `BaseApplication.onCreate`؛ ثبت هر خطای startup در `Android/data/<pkg>/files/logs/xart-startup-crash.txt` + `files/logs/xart-startup-crash.txt`، نشانگر مراحل در `xart-startup-trace.txt`، زنجیره‌کردن uncaught handler. هیچ استثنای کشنده‌ای را نمی‌بلعد. |

### ۱۱.۳ وضعیت تأیید (صادقانه)

- **تأییدشده:** علت با خواندن کد به‌صورت قطعی مشخص شد (ترتیب بالا)؛ CI روی کامیت `1f0896e` سبز است؛ Release `v1.11-build-121` با ۴ APK منتشر شد.
- **تأیید نشده:** اجرای واقعی روی دستگاه. در این محیط دستگاه اندروید / emulator / adb وجود ندارد و دانلود دارایی Release با ابزار محلی مسدود است؛ بنابراین «رسیدن به صفحهٔ اصلی» فقط با نصب همین build 121 روی گوشی قابل تأیید است.
- **اگر build 121 باز هم بسته شد:** فایل `Android/data/org.thunderdog.challegram/files/logs/xart-startup-crash.txt` (یا `files/logs/xart-startup-crash.txt`) و `xart-startup-trace.txt` آخرین مرحلهٔ رسیده‌شده و stack trace دقیق را دارند؛ همان دو فایل برای تشخیص کافی‌اند.

---

## ۱۲. ریشهٔ واقعی کرش build 121 — با شاهد دستگاه (CI emulator)

### ۱۲.۱ شاهد

پس از آنکه خط لولهٔ شاهد CI درست شد (AVD با `android-emulator-runner` ساخته می‌شود و
اسکریپت خودمان نصب/اجرا/logcat را انجام می‌دهد)، شاهد واقعی از دستگاه گرفته شد:

- `docs/ci-evidence/run-132/03-install.txt`: `Success`
- `docs/ci-evidence/run-132/04-am-start.txt`: `Status: ok`, `MainActivity`
- `docs/ci-evidence/run-132/05-process.txt`: **هیچ pid نیست** (پروسه مرد) و
  `topResumedActivity = nexuslauncher` (به لانچر برگشته)
- `docs/ci-evidence/run-132/07-logcat-relevant.txt`:

```
E AndroidRuntime: FATAL EXCEPTION: main
E AndroidRuntime: Process: com.xart.sh.manager, PID: 2476
E AndroidRuntime: java.lang.AssertionError: Invalid database handle: 2
E AndroidRuntime:   at me.vkryl.leveldb.NativeBridge.store(NativeBridge.java:111)
E AndroidRuntime:   at me.vkryl.leveldb.NativeBridge.put(NativeBridge.java:729)
E AndroidRuntime:   at me.vkryl.leveldb.NativeBridge.dbPutLong(NativeBridge.java:752)
E AndroidRuntime:   at me.vkryl.leveldb.LevelDB.putLong(LevelDB.java:1144)
E AndroidRuntime:   at org.thunderdog.challegram.unsorted.Settings.trackInstalledApkVersion(Settings.java:7452)
E AndroidRuntime:   at org.thunderdog.challegram.unsorted.Settings.<init>(Settings.java:930)
E AndroidRuntime:   at org.thunderdog.challegram.unsorted.Settings.instance(Settings.java:201)
E AndroidRuntime:   at org.thunderdog.challegram.unsorted.AppState.initApplicationImpl(AppState.kt:54)
E xart-startup: start-up failure at stage [BaseApplication: AppContext.init]: Invalid database handle: 2
```

یعنی علت **۱۲۱**، نه JNI و نه ترتیب boot، بلکه **پل LevelDB جاوا (`vkryl/leveldb/NativeBridge.java`)**
بود که در این پروژه به‌جای `leveldbjni.so` نوشته شده است.

### ۱۲.۲ ریشه

`LevelDB.Editor` (فایل `LevelDB.java`) برای نوشتن‌های داخل batch، **handle دستهٔ batch**
را با `isBatch = true` می‌فرستد (`LevelDB.java:1144`):

```java
NativeBridge.dbPutLong(batchPtr, true, key, value);
```

اما `NativeBridge.put()` **قبل از** بررسی `isBatch`، `store(ptr)` را صدا می‌زد.
`batchPtr` در نقشهٔ `batches` است نه `stores`؛ پس `store(2)` و در نتیجه
`AssertionError("Invalid database handle: 2")` پرتاب می‌شد — در نخستین نوشتن
`Settings()` (`trackInstalledApkVersion`)، یعنی در `Application.onCreate`.

### ۱۲.۳ اصلاح‌ها (`vkryl/leveldb/NativeBridge.java`)

| نقص | اصلاح |
|---|---|
| `put()` در حالت `isBatch=true` ابتدا `store(ptr)` را صدا می‌زد | ابتدا `isBatch` بررسی می‌شود؛ در حالت batch فقط `batch(ptr)` |
| `dbBatchClear()` فروشگاه زنده را **فوراً** پاک می‌کرد (قبل از `dbBatchPerform` و حتی اگر batch هرگز perform نشود) | فقط دستهٔ معلق را ریست می‌کند (`clear` flag)؛ پاک‌سازی واقعی داخل `dbBatchPerform()` انجام می‌شود — مثل `LevelDB::WriteBatch::Clear` |
| `dbBatchClear()` و `dbBatchRemove()` با handle نامعتبر بی‌صدا رد می‌شدند | مثل بقیه، `AssertionError` صادقانه |
| `dbBatchPerform()` پرچم `clear` را «مصرف» نمی‌کرد و batch را کامل ریست نمی‌کرد | پس از اعمال: `b.clear = false` به‌همراه پاک‌سازی `puts/removes/removePrefixes` |

همچنین `Settings.instance()` دیگر خطای واقعی سازنده را با یک `AssertionError` بی‌متن
پنهان نمی‌کند (`startupFailure` نگه داشته می‌شود و `hasInstance` ریست می‌شود).

### ۱۲.۴ نتیجهٔ تأییدشده روی دستگاهِ CI (run-134)

- `install`: Success؛ `am start`: `LaunchState: COLD`, `Status: ok`
- پس از ۳۰ ثانیه: **پروسه زنده است** (`pid=3493`) و
  `topResumedActivity = com.xart.sh.manager/org.thunderdog.challegram.MainActivity`
- `07-logcat-relevant.txt`: **هیچ** `FATAL EXCEPTION` / `AndroidRuntime` / `xart-startup` نیست
- `09-app-logs.txt`: فایل `xart-startup-crash.txt` **وجود ندارد** (یعنی کرشی رخ نداده) و
  `xart-startup-trace.txt` تا مرحلهٔ آخر رسیده است:

```
BaseApplication.onCreate start
initApplicationImpl: CrashManager
initApplicationImpl: Settings
initApplicationImpl: Settings done
initApplicationImpl: DeviceTokenRetriever
initApplicationImpl: TdlibManager
initApplicationImpl: TdlibManager done
BaseApplication: AppContext.init done
```

یعنی زنجیرهٔ کامل `Application.onCreate → Settings → TdlibManager → AppContext.init`
بدون استثنا کامل شد و `MainActivity` در foreground باقی ماند.

### ۱۲.۵ محدودیت صادقانه

این شاهد از **امولاتور API 34 (x86_64)** در GitHub Actions است، نه گوشی واقعی.
اثباتِ «کاربر می‌تواند صفحهٔ اصلی را ببیند و از آن استفاده کند» با
`docs/ci-evidence/run-*/phases/01-home.png` و `01-home.xml` (اسکرین‌شات و سلسله‌مراتب UI)
و تست‌های فازهای بعدی (force-stop، background/foreground، rotation) بررسی می‌شود.
