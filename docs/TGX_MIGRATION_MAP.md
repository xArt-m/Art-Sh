# نقشه اتصال کامل: Telegram X UI → Shad Adapter → Existing Shad Engine → Real Shad Servers

نسخه ۱.۱۰ (110) — بازسازی اساسی رابط بر مبنای Telegram X ( genealogical replacement، نه تغییر رنگ).

## ۱. بخش‌هایی که کاملاً کنار گذاشته شدند (رابط قدیمی xArt Sh)
| قدیمی | وضعیت در نسخه ۱.۱۰ |
|---|---|
| `ChatsScreen.kt` (سربرگ آواتار + تب‌بار + پنل شناور حساب) | **از مسیر اجرا خارج شد** (فایل برای مرجع نگه داشته شده، توسط `MainActivity` فراخوانی نمی‌شود) |
| `MainActivity`bottom navigation (گفتگوها/حساب‌ها/تنظیمات) | **حذف کامل**؛ هیچ Bottom Navigation در هیچ صفحه‌ای وجود ندارد |
| حباب/چیدمان قدیمی `ChatScreen.kt` | **جایگزین** با `tgx/TgxChatScreen.kt` (سربرگ مخاطب، حباب Telegram X، کادر نوشتن، منوی عملیات) |
| پنل پیام‌های کپسولی / Glass | **جایگزین** با پالت و چیدمان Telegram X (`tgx/TgxTheme.kt`) |
| منوی شناور حساب در گوشه بالا | **جایگزین** با منوی کناری Telegram X (`tgx/TgxDrawer.kt`) با سربرگ حساب و لیست expansion حساب‌ها |

> مطابق دستور «هیچ فایل یا پروژه قبلی را بدون ضرورت حذف نکن»، فایل‌های UI قدیمی پاک نشده‌اند، اما **هیچ‌یک در مسیر اجرا (entry point) قرار ندارند**.

## ۲. رابط جدید مبتنی بر Telegram X (`app/src/main/java/com/xart/sh/manager/tgx/`)
| فایل | مسئولیت | مرجع upstream Telegram X |
|---|---|---|
| `TgxTheme.kt` | پالت Night/Day Telegram X، Edge-to-Edge، وضعیت نوار سیستم | `theme/ThemeManager.java`, `theme/ColorId.java` |
| `ShadUiAdapter.kt` | **تنها لایه Adapter**: تبدیل مدل‌های Shad به مدل UI و جایگزینی متغیرها، بدون ایجاد وضعیت/شماره جعلی | لایه جداکننده UI ← `Tdlib` |
| `TgxApp.kt` | میزبان تک‌активیتی، `ModalNavigationDrawer`, ناوبری صفحات، سینک پیش‌زمینه، Deep Link، Back | `MainActivity.java`, `NavigationController.java`, `DrawerController.java` |
| `TgxDrawer.kt` | منوی کناری: سربرگ حساب فعال، شماره، expansion لیست حساب‌ها، مخاطبین، پیام‌های ذخیره‌شده، تنظیمات، راهنما، حالت شب/روز | `navigation/DrawerController.java`, `DrawerHeaderView.java` |
| `TgxChatsScreen.kt` | نوار بالا با آیکون منو، تب‌های افقی (چت‌ها/مخاطبین/پوشه‌ها)، جستجو، لیست متراکم، بج خوانده‌نشده، FAB | `ui/MainController.java`, `ui/ChatsController.java`, `navigation/FloatingButton.java` |
| `TgxChatScreen.kt` | سربرگ مخاطب، حباب‌های ورودی/خروجی، زمان، تیک واقعی، بارگذاری تدریجی تاریخچه، کادر نوشتن + Quick Messages، منوی عملیات | `ui/MessagesController.java`, `component/chat/InputView.java`, `component/user/BubbleView.java` |
| `TgxQuickMessagesSheet.kt` | پنل اختصاصی Quick Messages جایگزین ایموجی (جستجو، دسته، متن کامل، درج بدون ارسال) | جایگزین `ui/EmojiListController.java` |
| `TgxContactsScreen.kt` | مخاطبین واقعی شاد، جستجو، کپی شماره، بازکردن گفتگو | `ui/ContactsController.java` |
| `TgxSettingsScreen.kt` | تنظیمات Telegram X: حساب‌ها، پیام‌های آماده، متغیرها، شماره‌ها، اعلان، تم، درباره/GPLv3 | `ui/SettingsController.java` |

## ۳. موتور شاد (دست‌نخورده، مرجع اصلی)
`shad/ShadTransport.kt` ← `ShadCrypto.kt` ← `ShadKeyDerivation.kt` ← `IranLmsShadClient.kt` ← `ShadService.kt`
← `accounts/AccountManager.kt` + `messaging/MessagingRepository.kt` ← `data/AppDatabase.kt` + `security/SecureStore.kt`
← `notifications/NotificationHelper.kt` + `SyncWorker.kt`.

**تنها تغییرات افزودنی در موتور:** `MessagingRepository.savedMessagesChat()` و `syncSavedMessages()` (پیام‌های ذخیره‌شده واقعی با `object_guid = user_guid` خود حساب) و `syncHistory(..., progressive)` — بدون تغییر در پروتکل، سرورها یا رمزنگاری.

## ۴. نقشه اتصال صفحه به تابع موتور
| صفحه TGX | Adapter | متد Repository / Engine |
|---|---|---|
| منوی کناری ← حساب‌ها | `ShadUiAdapter.account` | `AccountManager.observeAccounts`, `setActive`, `removeAccount`, `reconnect`, `requestCode`, `verifyCode` |
| منوی کناری ← پیام‌های ذخیره‌شده | `ShadUiAdapter.chat` | `MessagingRepository.savedMessagesChat`, `syncSavedMessages` → `getMessages(ownGuid)` |
| لیست گفتگوها (همه حساب‌ها) | `ShadUiAdapter.chat` | `MessagingRepository.observeChats`, `observeSearch`, `syncAllAccounts`, `pollAllAccounts` → `getChats`, `getChatUpdates` |
| صفحه گفتگو | `ShadUiAdapter.message` | `observeMessages`, `syncHistory`, `sendText`, `markRead`, `deleteMessage`, `editMessage`, `sendFile`, `downloadMessageFile` |
| Quick Messages و متغیرها | `ShadUiAdapter.expandQuickTemplate` | `TemplateDao` + مقادیر واقعی از `Chat.contactPhone` / `ShadAccount.phone` |
| شماره‌ها و مخاطبین | `ShadUiAdapter.account` | `Chat.contactPhone` + `ShadAccount.phone` (فقط داده واقعی) |
| اعلان‌ها | — | `NotificationHelper` + `MessagingRepository.notifyFreshIncoming` + `SyncWorker` |

## ۵. ممنوعیت‌های اجراشده
- صفر Bottom Navigation.
- صفر پنل ایموجی؛ دکمه Emoji کادر نوشتن → Quick Messages.
- صفر تماس/دعوت دوستان نمایشی (چون Shad API فعلی پشتیبانی عملیاتی آن را ندارد؛ طبق دستور فقط در صورت پشتیبانی واقعی نمایش داده می‌شود).
- صفر اتصال/SDK/native/TDLib/MTProto تلگرامی؛ `.attheme` و فونت/آیکون‌ها فقط دارایی بصری GPLv3.

## ۶. ترتیب اجرا و فایل‌های تغییرکرده
1. بررسی دو سورس → `docs/TELEGRAM_X_UI_AUDIT.md`, `docs/DEPENDENCY_AUDIT.md`
2. نقشه اتصال → این سند
3. موتور شاد تثبیت + دو متد افزودنی واقعی → `messaging/MessagingRepository.kt`
4. جداسازی رابط قدیمی از مسیر اجرا → `MainActivity.kt`
5. Adapter → `tgx/ShadUiAdapter.kt`
6. تم TGX → `tgx/TgxTheme.kt`
7. منوی کناری + صفحه اصلی + چت + Quick Messages + مخاطبین + تنظیمات → `tgx/*.kt`
8. بیلد و تست CI → `.github/workflows/android.yml`
