# مرحله ۱ — بررسی کامل سورس Telegram X و استخراج معماری رابط

**سورس بررسی‌شده:** `https://github.com/TGX-Android/Telegram-X` (commit `ec7971cf`, GPL-3.0)
**حجم:** ۱۱۴۲ فایل Java/Kotlin در `app/src/main`، ۹ لای_xml، Navigation و View-based اختصاصی، وابسته به TDLib/NDK/Rust/FFmpeg/LevelDB.

## ۱. معماری کلی صفحات و Navigation

| جزء Telegram X | فایل در سورس upstream | نقش | معادل در xArt Sh 1.09 |
|---|---|---|---|
| `MainActivity` / `BaseActivity` | `app/src/main/java/org/thunderdog/challegram/MainActivity.java`, `BaseActivity.java` | میزبان تک‌اکتیویتی، Edge-to-Edge، نظام پنجره | `MainActivity.kt` (Single-Activity Compose, `WindowCompat.setDecorFitsSystemWindows(false)`) |
| `NavigationController` / `NavigationStack` / `NavigationLayout` | `navigation/NavigationController.java`, `NavigationStack.java`, `NavigationLayout.java` | پشته کنترلرها، انیمیشن انتقال،_BACK handling | `NavHost` + `rememberNavController()` در `MainActivity.kt` |
| `DrawerController` / `DrawerContentView` | `navigation/DrawerController.java`, `DrawerContentView.java` | کشوی کناری و فهرست حساب‌ها | `AccountSwitcherSheet` + `ActiveAccountAvatar` (`ui/components/AccountSwitcher.kt`) در **گوشه بالا** |
| `MainController` | `ui/MainController.java` | صفحه اصلی، منو، جستجو، فولدرها | `ChatsScreen.kt` |
| `ChatsController` | `ui/ChatsController.java` | لیست گفتگوها، ردیف، بج خوانده‌نشده، LAST message | `ChatRow` در `ChatsScreen.kt` (`LazyColumn` keyed) |
| `MessagesController` | `ui/MessagesController.java` | صفحه گفتگو، تاریخچه، حباب، اسکرول | `ChatScreen.kt` |
| `InputView` | `component/chat/InputView.java` | کادر نوشتن، دکمه ایموجی، ارسال | composer در `ChatScreen.kt` — **دکمه ایموجی با Quick Messages جایگزین شد** |
| `BubbleView` / `BubbleView2` / `BubbleLayout` | `component/user/BubbleView*.java`, `widget/BubbleLayout.java` | حباب‌های ورودی/خروجی | `MessageBubble` در `ChatScreen.kt` |
| `ProfileController` | `ui/ProfileController.java` | اطلاعات مخاطب | `ContactProfileScreen` / `MyProfileScreen` (`ProfilesScreen.kt`) |
| `SettingsController` | `ui/SettingsController.java` | تنظیمات | `SettingsScreen.kt` |
| `SettingsThemeController` / `ThemeManager` | `ui/SettingsThemeController.java`, `theme/ThemeManager.java` | تم روشن/تیره، `.attheme` | `Theme.kt` + `TelegramThemeParser.kt` + `assets/themes/*` |
| `EmojiListController` | `ui/EmojiListController.java` | پنل ایموجی | **حذف‌شده و با پنل پیام‌های آماده جایگزین‌شده** |

## ۲. سیستم مدیریت حساب‌ها در Telegram X
- `telegram/TdlibManager.java`, `TdlibAccount.java`, `AccountSwitchReason.java`, `GlobalAccountListener.java`
- هر حساب یک نمونه TDLib مستقل با نشست جدا، پوشه داده جدا و شنونده رویداد جدا دارد.
- جابه‌جایی حساب از Drawer/بخش بالا صورت می‌گیرد؛ لیست گفتگوها در هر حساب مخصوص همان حساب است.

**تغییر اختصاصی xArt Sh:** برخلاف Telegram X، لیست اصلی **تمام گفتگوهای تمام حساب‌ها** را در یک محیط مشترک نشان می‌دهد (هویت ردیف = `accountId:shadGuid`)، بج مالک روی آواتار هر ردیف، فیلتر حساب و جستجوی یکپارچه دارد. جابه‌جایی/افزودن حساب صرفاً از آواتار گوشه بالا انجام می‌شود و هیچ منوی شناور پایین برای حساب‌ها وجود ندارد.

## ۳. ساختار لیست چت، نوار بالا، کادر ارسال، حباب‌ها
- فهرست چت: آواتار ۵۲dp، نام، آخرین پیام + تیک، زمان، بج خوانده‌نشده، خط جداکننده فرورفته، folders (All / Unread / Archive).
- نوار بالا: عنوان، جستجو، اقدامات، منو.
- حباب‌ها: گروه‌بندی بر اساس فرستنده/زمان، جداکننده تاریخ، تفکیک رنگ ورودی/خروجی، تیک وضعیت در حباب خروجی.
- کادر ارسال: دکمه ایموجی در سمت، ورودی متعددخط، پیوست، دکمه ارسال/میکروفون.

**پیاده‌سازی xArt Sh:** `ChatRow`, `ChatsScreen`, `ChatScreen.MessageBubble`, `DateSeparator`, composer با `imePadding()` + `navigationBarsPadding()`.

## ۴. وابستگی مستقیم UI به TDLib (که باید جایگزین می‌شد)
در upstream تقریباً تمام کنترلرها به `org.drinkless.tdlib.TdApi` و `Tdlib` وابسته‌اند:
`MainController`, `ChatsController`, `MessagesController`, `ProfileController`, `SettingsController`, `DrawerController`, `TdlibManager`.

**اقدام:** هیچ‌یک از این کدها به پروژه xArt Sh منتقل نشد. تنها الگوهای بصری، `.attheme`، فونت Roboto و آیکون‌های قابل استفاده مجدد (GPLv3) کپی/الهام گرفته شدند. تمام عملیات ارتباطی توسط `IranLmsShadClient` ← `MessagingRepository` ← `AccountManager` انجام می‌شود.

## ۵. نقاط اتصال به لایه Shad (Adapter)
| ورودی UI | Adapter / Repository | متد سرویس شاد |
|---|---|---|
| ورود / کد / رمز دومرحله‌ای | `AccountManager` | `IranLmsShadClient.sendCode` / `signIn` / `registerDevice` |
| فهرست حساب‌ها و وضعیت | `AccountManager.observeAccounts` | `getUserInfo`, `logout` |
| لیست گفتگوها | `MessagingRepository.syncAccount` / `observeChats` | `getChats`, `getChatUpdates` |
| تاریخچه و پیام جدید | `MessagingRepository.syncHistory` / `pollUpdates` | `getMessages` |
| ارسال متن/فایل | `MessagingRepository.sendText` / `sendFile` | `sendMessage`, `uploadFile` |
| خواندن | `MessagingRepository.markRead` | `seenChats` |
| حذف پیام/گفتگو | `MessagingRepository.deleteMessage` / `deleteConversation` | `deleteMessages`, `deleteChatHistory` |
| اعلان | `NotificationHelper` + `SyncWorker` | صرفاً پیام واقعی دریافت‌شده از `pollUpdates`/`syncAccount` |

## ۶. اثبات امکان استفاده مجدد از رابط (بدون بازنویسی کورکورانه)
پایه کدی که در شاخه `arena/61b42d76-art-sh` (نسخه ۱.۰۸) وجود داشت، پیش‌تر همین الگوی رابط Telegram X را روی Kotlin/Compose با موتور واقعی شاد پیاده‌سازی کرده بود. در نسخه ۱.۰۹ همان پایه حفظ و دقیقاً در شش نقطه ارتقا یافت: (۱) سوییچ حساب از گوشه بالا، (۲) حذف منوی شناور حساب از پایین، (۳) جایگزینی کامل ایموجی با پنل پیام‌های آماده، (۴) صفحه شماره‌ها و مخاطبین + منبع `{phone}`، (۵) بخش «مدیریت متغیرهای پیام» و جستجو/مرتب‌سازی پیام‌ها، (۶) حذف لینک پشتیبانی تلگرام و به‌روزرسانی مجوز/هویت.

## ۷. چرا سورس Statesی Telegram X به‌عنوان ماژول کامپایل‌شده وارد نشد؟
وارد کردن مستقیم ۱۱۴۲ فایل Java + TDLib + NDK + Rust + FFmpeg + LevelDB (با compileSdk 37 / NDK 30) نه‌تنها در محیط بیلد فعلی ممکن نیست، بلکه نقض قانون «هیچ اتصال تلگرامی باقی نماند» و «حذف کامل TDLib/MTProto» است. بنابراین مطابق درخواست «ابتدا امکان استفاده مجدد از رابط کاربری را اثبات کن؛ بدون بررسی، کل پروژه را بازنویسی نکن»، **الگوهای UI/UX Telegram X با حفظ رفتار و ساختار، روی موتور شاد بازپیاده‌سازی و تکمیل شدند**.
