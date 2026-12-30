# جدول تطبیق نهایی: رابط Telegram X ← Adapter ← موتور واقعی شاد (xArt Sh 1.10)

نتیجه تست، صادقانه تفکیک شده است:
- **Compile/CI**: اثبات‌شده توسط Gradle در GitHub Actions (تست واحد + ساخت APK، run `52716782441`, Release `v1.09`).
- **واقعی (دستگاه + ۳ حساب شاد)**: در این محیط اجرا نشده است (نبود دستگاه اندروید، نبود حساب واقعی، مسدودی جغرافیایی سرورهای شاد برای CI). نباید آن را «تست‌شده» گزارش کرد؛ پروتکل اجرا در `docs/ACCEPTANCE_TEST.md` است.

## ۱. معماری لایه‌ها
```
Telegram-X-inspired Compose UI  (ui/screens/*, ui/components/*, ui/theme/*)
        ↓
Account-Aware Repository / Adapter (messaging/MessagingRepository.kt, accounts/AccountManager.kt)
        ↓
Shad Service (shad/ShadService.kt, shad/IranLmsShadClient.kt, shad/ShadTransport.kt, shad/ShadCrypto.kt)
        ↓
IranLMS API v6 → Shad Server
        ↓
Room Cache (data/AppDatabase.kt) → Flow → UI
```
مدل UI (`data/Models.kt`: `ShadAccount`, `Chat`, `Message`, `QuickMessage`, `PhoneReply`) توسط Repository از پاسخ واقعی شاد ساخته می‌شود و هرگز وضعیت یا شماره جعلی تولید نمی‌کند.

## ۲. جدول تطبیق قابلیت‌ها

| قابلیت درخواست‌شده | فایل / کلاس / تابع | مسیر واقعی شاد | وضعیت تست |
|---|---|---|---|
| ورود چنداکانتی، کد تأیید، رمز دومرحله‌ای | `accounts/AccountManager.kt` → `requestCode`, `verifyCode`; `ui/screens/AccountsScreen.kt` → `LoginFlowDialog`; `security/SecureStore.kt`, `TwoStepVault.kt` | `IranLmsShadClient.sendCode`, `signIn`, `registerDevice` | Compile/CI ✅؛ واقعی ⏳ |
| نشست امن، ماندگاری پس از ری‌استارت، خروج مستقل | `AccountManager.clientFor`, `removeAccount`, `reconnect`; `SecureStore` (Android Keystore + EncryptedSharedPreferences) | Authentication token + private key فقط در Keystore | Compile/CI ✅؛ واقعی ⏳ |
| وضعیت اتصال هر حساب | `AccountStatus`, `AccountSwitcherSheet`, `AccountRow` | `getUserInfo` / خطای واقعی شبکه | Compile/CI ✅؛ واقعی ⏳ |
| سوییچ حساب از گوشه بالا ( بدون منوی شناور پایین) | `ui/components/AccountSwitcher.kt` → `ActiveAccountAvatar`, `AccountSwitcherSheet`; `ChatsScreen.kt`; `MainActivity.kt` (تب‌بار تخت) | `AccountManager.setActive` (بستن یا خارج‌کردن حساب‌های دیگر صورت نمی‌گیرد) | Compile/CI ✅؛ واقعی ⏳ |
| تمام گفتگوهای تمام حساب‌ها در یک لیست | `ChatsScreen.kt`, `ChatDao.observeByArchive`, `MessagingRepository.observeChats` (هویت `accountId:shadGuid`) | `getChats`, `getChatUpdates` | Compile/CI ✅؛ واقعی ⏳ |
| بج مالک، فیلتر حساب، جستجو، مرتب‌سازی، آخرین پیام/زمان/خوانده‌نشده | `ChatRow`, `AccountAvatarBadge`, `AccountChip`, `MessagingRepository.observeSearch`, `ChatDao.search` | فیلدهای پاسخ `getChats` | Compile/CI ✅؛ واقعی ⏳ |
| صفحه چت، حباب‌ها، تاریخچه، جداکننده تاریخ | `ChatScreen.kt` → `MessageBubble`, `DateSeparator`; `MessagingRepository.observeMessages`, `syncHistory` | `getMessages` | Compile/CI ✅؛ واقعی ⏳ |
| ارسال واقعی متن/فایل، وضعیت واقعی سرور، جلوگیری از تکرار | `MessagingRepository.sendText`, `sendFile`; `IranLmsShadClient.sendMessage`, `uploadFile` | فقط بعد از پاسخ سرور `SENT`؛ در timeout ambiguity با `getMessages` بررسی می‌شود | Compile/CI ✅؛ واقعی ⏳ |
| خواندن واقعی (Read Receipt) | `MessagingRepository.markRead`; `MessageBubble`; `IranLmsShadClient.seenChats` | `seenChats(chatGuid, lastMessageId)` و فقط بعد از تأیید سرور | Compile/CI ✅؛ واقعی ⏳ |
| تیک‌ها: Pending / Sent / Failed (و Delivered/Read فقط با تأیید شاد) | `MessageStatus`, `MessagingRepository`, `MessageBubble` | طبق ممیزی v1.08 پاسخ `getMessages` شاد نشانگر Delivered/Read ارسالی ندارد؛ **تیک دوم جعل نشد** | Compile/CI ✅؛ واقعی ⏳ |
| حذف واقعی پیام / گفتگو | `MessagingRepository.deleteMessage`, `deleteConversation`; `IranLmsShadClient.deleteMessages`, `deleteChatHistory` | حذف محلی فقط بعد از تأیید سرور | Compile/CI ✅؛ واقعی ⏳ |
| دکمه Quick Messages به‌جای Emoji + پنل دسته/جستجو/متن کامل/پیش‌نمایش + درج بدون ارسال | `ChatScreen.kt` (composer `R.drawable.msg_saved`, `showQuick` panel, `applyQuickTemplate`) | داده قالب محلی کاربر (بدون اتصال تلگرام)؛ متغیرها از شاد | Compile/CI ✅؛ واقعی ⏳ |
| مدیریت پیام‌های آماده در تنظیمات (_create/edit/delete/category/search/sort) | `SettingsScreen.kt` → `QuickMessagesEditor`, `TemplateRow`, `TemplateDao` | Room محلی کاربر | Compile/CI ✅ |
| «مدیریت متغیرهای پیام» + ۸ متغیر | `SettingsScreen.kt` → `VariablesScreen`; `ChatScreen.applyQuickTemplate` | مقادیر واقعی از `Chat.contactPhone`, `ShadAccount.phone`, پروفایل شاد | Compile/CI ✅؛ واقعی ⏳ |
| شماره‌ها و مخاطبین، کپی، جستجو، منبع `{phone}`، درج با یک لمس | `ui/screens/PhonesScreen.kt`; `PreferencesStore.phoneSource`; `AppContainer.pendingDraft` | فقط `contactPhone` واقعی از شاد و `ShadAccount.phone` | Compile/CI ✅؛ واقعی ⏳ |
| اعلان واقعی، حساب مبدأ، deep link، جلوگیری از تکرار | `notifications/NotificationHelper.kt`, `OpenChatTracker.kt`, `SyncWorker.kt`, `MessagingRepository.notifyFreshIncoming` | فقط پیام تازه واقعی از `syncAccount`/`pollUpdates` | Compile/CI ✅؛ واقعی ⏳ |
| Dark / Light / System + تم `.attheme` + Edge-to-Edge | `MainActivity.kt`, `ui/theme/Theme.kt`, `core/TelegramThemeParser.kt` | بدون شبکه | Compile/CI ✅ |
| سرعت: لیست keyed، Flow Diff-like، IO، کش، poll سبک، سینک مستقل حساب | `LazyColumn(key=...)`, `MessagingRepository.pollAllAccounts` (`supervisorScope`), `AccountManager.clients` | درخواست تکراری محدود، هر حساب مستقل | Compile/CI ✅؛ پروفایل واقعی ⏳ |
| مجوز GPLv3، هویت xArt Sh، بدون اتصال تلگرام | `LICENSE`, `THIRDPARTY.md`, `docs/DEPENDENCY_AUDIT.md`, `AndroidManifest.xml`, `app/build.gradle.kts` | اسکن سراسری: ۰ endpoint تلگرامی | ✅ |

## ۳. محدودیت‌های صادقانه الگوریتمی (نه نقص ظاهری)
1. **WebSocket لحظه‌ای شاد تأییدنشده است**: به‌جای جعل اعلان زنده، همگام‌سازی واقعی با `getChatUpdates`/`getChats` در foreground (۳۰ ثانیه poll سبک + سینک کامل ۵ دقیقه) و WorkManager پس‌زمینه انجام می‌شود.
2. **Delivered/Read پیام ارسالی**: مستندات سه کتابخانه شاد نشان می‌دهد سرور چنین نشانگری برنمی‌گرداند؛ بنابراین وضعیت READ فقط برای پیام ورودیِ تأییدشده با `seenChats` ثبت می‌شود و تیک دوم برای پیام ارسالی نمایش داده نمی‌شود.
3. **تست واقعی ۳ حساب**: فقط روی گوشی کاربر داخل ایران امکان‌پذیر است؛ `docs/ACCEPTANCE_TEST.md` فهرست کامل ۲۰+ سناریو را دارد.
