# نقشه اتصال کامل: Telegram X UI → Shad Adapter → Existing Shad Engine → Real Shad Servers

نسخه ۱.۱۰ (110) — رابط Telegram X به‌عنوان رابط اصلی و انحصاری محصول؛ موتور شاد بدون بازنویسی پشت آن.

## ۱. بخش‌هایی که کاملاً از مسیر اجرا خارج شدند (رابط قدیمی xArt Sh)

| قدیمی | وضعیت در نسخه ۱.۱۰ |
|---|---|
| `ui/screens/ChatsScreen.kt` (نوار بالا با آواتار حساب + تب‌بار + پنل شناور حساب) | **از مسیر اجرا خارج شد** — فایل با `@Deprecated` برای مرجع باقی مانده و از `MainActivity`/`TgxApp` فراخوانی نمی‌شود |
| Bottom Navigation نسخه ۱.۰۹ در `MainActivity.kt` | **حذف کامل** — هیچ Bottom Navigation در هیچ صفحه‌ای وجود ندارد |
| `ui/screens/ChatScreen.kt` (حباب/چیدمان قدیمی) | **از مسیر اجرا خارج شد** (`@Deprecated`)؛ جای آن `tgx/TgxChatScreen.kt` |
| پنل شناور حساب گوشه بالا (`AccountSwitcher`) | **جایگزین** با منوی کناری Telegram X (`tgx/TgxDrawer.kt`) |
| پالت/گرادیان Glass و `.attheme` به‌عنوان پایه چیدمان | **جایگزین** با پالت تخت Telegram X (`tgx/TgxTheme.kt`)؛ `.attheme` فقط به‌عنوان رنگ‌آمیزی اختیاری |

> طبق دستور «هیچ فایل یا پروژه قبلی را بدون ضرورت حذف نکن»، فایل‌های قدیمی حذف نشده‌اند؛ فقط هیچ‌کدام در مسیر اجرا نیستند.

## ۲. رابط جدید مبتنی بر Telegram X (`app/src/main/java/com/xart/sh/manager/tgx/`)

| فایل | مسئولیت | مرجع upstream Telegram X |
|---|---|---|
| `TgxTheme.kt` | پالت Night/Day تخت Telegram X (`#17212B`, `#0E1621`, `#2B5278`, `#182533`, `#2AABEE` / `#FFFFFF`, `#F4F4F4`, `#EEFFDE`, `#3390EC`)، رنگ نوار سیستم، Edge-to-Edge، هم‌گام‌سازی `XArtColors` برای صفحات مشترک | `theme/ThemeManager.java`, `theme/ColorId.java` |
| `ShadUiAdapter.kt` | **تنها لایه Adapter**: `UiAccount`, `UiChat`, `UiMessage`, `UiDelivery`; فقط نگاشت مدل و بسط ۸ متغیر پیام آماده؛ هیچ وضعیت/شماره جعلی نمی‌سازد | لایه جداکننده UI در TGX ← `Tdlib` |
| `TgxEntry.kt` (`TgxApp`) | میزبان تک‌اکتیویتی: NavHost بدون Bottom Navigation، همپوشانی منوی کناری، دیپ‌لینک اعلان، `LoginFlowDialog` واقعی شاد، صفحه «پیام جدید» | `MainActivity.java`, `NavigationController.java`, `DrawerController.java` |
| `TgxDrawer.kt` | منوی کناری: سربرگ حساب فعال + شماره واقعی + وضعیت اتصال، باز/بسته کردن فهرست نامحدود حساب‌ها با آواتار/نام/شماره/خروج، افزودن حساب، گفتگوها، مخاطبین، پیام‌های ذخیره‌شده، تنظیمات، حالت شب/روز، راهنما | `navigation/DrawerController.java`, `DrawerHeaderView.java` |
| `TgxChatsScreen.kt` | نوار بالا با آیکون منو، تب‌های افقی (چت‌ها با شمارنده خوانده‌نشده / مخاطبین / پوشه ۱ / پوشه ۲)، جستجو، فیلتر حساب، لیست متراکم با آواتار گرد/نام/آخرین پیام/زمان/بج/بی‌صدا/بج مالک، انتخاب گروهی + حذف واقعی، FAB نوشتن پیام | `ui/MainController.java`, `ui/ChatsController.java`, `navigation/FloatingButton.java` |
| `TgxChatScreen.kt` | سربرگ مخاطب (نام، آنلاین/نام کاربری/حساب مالک، منوی اطلاعات/سکوت/حذف تاریخچه)، حباب‌های ورودی/خروجی TGX، جداکننده روز، زمان، تیک واقعی، جستجو در پیام، بارگذاری تدریجی تاریخچه، منوی عملیات پیام (پاسخ/کپی/ویرایش/حذف واقعی/جزئیات)، کادر نوشتن + Quick Messages + پیوست واقعی | `ui/MessagesController.java`, `component/chat/InputView.java`, `component/user/BubbleView.java` |
| `TgxQuickMessagesSheet.kt` | پنل Quick Messages جای دکمه Emoji: جستجو، دسته‌بندی، متن کامل، پیش‌نمایش متن بسط‌یافته، درج در کادر نوشتن بدون ارسال خودکار | جایگزین `ui/EmojiListController.java` |
| `TgxContactsScreen.kt` | مخاطبین واقعی شاد (`contactPhone` واقعی)، جستجو، کپی شماره، نمایش حساب مالک، بازکردن گفتگو | `ui/ContactsController.java` |
| `TgxSettingsScreen.kt` | حساب‌ها (اتصال مجدد/خروج/افزودن)، پیام‌های آماده (CRUD کامل + دسته + متغیر)، مدیریت متغیرها، شماره‌ها، اعلان‌ها (کلی/پیش‌نمایش/صدا/لرزش/هر حساب)، تم شب/روز/سیستم + ورود `.attheme`، زبان، راهنما، درباره + GPLv3 | `ui/SettingsController.java` |

## ۳. موتور شاد (بدون بازنویسی؛ مرجع اصلی)

`shad/ShadTransport.kt` → `ShadCrypto.kt` → `ShadKeyDerivation.kt` → `IranLmsShadClient.kt` → `ShadService.kt`
→ `accounts/AccountManager.kt` + `messaging/MessagingRepository.kt` → `data/AppDatabase.kt` + `security/SecureStore.kt` + `security/TwoStepVault.kt`
→ `notifications/NotificationHelper.kt` + `SyncWorker.kt` + `OpenChatTracker.kt`.

سرورهای واقعی بدون تغییر: `shgetdcmess.iranlms.ir`, `shadmessenger{125,152,180}.iranlms.ir`, `web.shad.ir`, `shstorage…` (فقط داخل `shad/`).
**تغییرات افزودنی موتور در ۱.۱۰:** `ChatDao.observeById` + `MessagingRepository.observeChat` (جریان زنده یک گفتگو)، `MessagingRepository.savedMessagesChat()` و `syncSavedMessages()` (پیام‌های ذخیره‌شده واقعی با `object_guid = user_guid` خود حساب). بدون تغییر در پروتکل، رمزنگاری یا سرورها.

## ۴. نقشه اتصال صفحه → Adapter → تابع موتور → RPC شاد

| صفحه TGX | Adapter | Repository / Engine | RPC واقعی شاد |
|---|---|---|---|
| منوی کناری ← حساب‌ها | `ShadUiAdapter.account` | `AccountManager.observeAccounts`, `setActive`, `removeAccount`, `reconnect` | `getUserInfo`, `logout` |
| افزودن حساب | — | `AccountManager.requestCode`, `verifyCode` + `LoginFlowDialog` | `sendCode`, `signIn`, `registerDevice`, `getUserInfo` |
| منوی کناری ← پیام‌های ذخیره‌شده | `ShadUiAdapter.chat` | `MessagingRepository.savedMessagesChat`, `syncSavedMessages` | `getMessages(object_guid = user_guid)` |
| صفحه اصلی (همه حساب‌ها) | `ShadUiAdapter.chat` | `MessagingRepository.observeChats`, `observeSearch`, `syncAllAccounts`, `deleteConversations`, `setMuted` | `getChats`, `getChatUpdates`, `deleteChatHistory` |
| صفحه گفتگو | `ShadUiAdapter.message` | `observeMessages`, `syncHistory`, `sendText`, `markRead`, `deleteMessage`, `editMessage`, `sendFile`, `downloadMessageFile` | `getMessages`, `sendMessage`, `seenChats`, `deleteMessages`, `editMessage`, `uploadFile`/`sendFile` |
| Quick Messages و متغیرها | `ShadUiAdapter.expandQuickTemplate` | `TemplateDao` + مقادیر واقعی `Chat.contactPhone`, `Chat.title`, `Chat.contactUsername`, `ShadAccount.phone` | — (بدون داده جعلی) |
| مخاطبین | `ShadUiAdapter.chat` | `MessagingRepository.observeChats` (فقط `contactPhone` غیرخالی) | `getChats`/`getUserInfo` |
| اعلان‌ها | — | `NotificationHelper` + `MessagingRepository.notifyFreshIncoming` + `SyncWorker` + `OpenChatTracker` | `getChatUpdates`/`getMessages` |

## ۵. ممنوعیت‌های اجراشده

- صفر Bottom Navigation.
- صفر پنل ایموجی؛ دکمه Emoji کادر نوشتن → Quick Messages.
- صفر تماس/دعوت دوستان نمایشی (API عملیاتی در موتور شاد وجود ندارد؛ طبق دستور فقط در صورت پشتیبانی واقعی نمایش داده می‌شود).
- صفر اتصال/SDK/native/TDLib/MTProto تلگرام؛ فونت/آیکون/`.attheme` فقط دارایی بصری GPLv3.
- حذف گروهی گفتگو، سکوت و حذف تاریخچه همه با تأیید سرور شاد؛ در خطا پیام خطای واقعی سرور نشان داده می‌شود.

## ۶. ترتیب اجرا و فایل‌های تغییرکرده در ۱.۱۰

1. بررسی دو سورس → `docs/TELEGRAM_X_UI_AUDIT.md`, `docs/DEPENDENCY_AUDIT.md`
2. نقشه اتصال → همین سند
3. تثبیت موتور شاد + متدهای افزودنی واقعی → `messaging/MessagingRepository.kt`, `data/AppDatabase.kt`
4. جداسازی رابط قدیمی از مسیر اجرا → `MainActivity.kt` (بازنویسی), `ui/screens/ChatsScreen.kt` و `ui/screens/ChatScreen.kt` (`@Deprecated`)
5. Adapter → `tgx/ShadUiAdapter.kt`
6. تم TGX → `tgx/TgxTheme.kt`
7. منوی کناری → `tgx/TgxDrawer.kt`
8. صفحه اصلی → `tgx/TgxChatsScreen.kt`
9. صفحه چت → `tgx/TgxChatScreen.kt`
10. Quick Messages → `tgx/TgxQuickMessagesSheet.kt`
11. مخاطبین → `tgx/TgxContactsScreen.kt`
12. تنظیمات → `tgx/TgxSettingsScreen.kt`
13. میزبان/ناوبری → `tgx/TgxEntry.kt`
14. بیلد و تست CI → `.github/workflows/android.yml` (نام artifact/release به `1.10`)
