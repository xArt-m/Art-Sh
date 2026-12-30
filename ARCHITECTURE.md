# Architecture — xArt Sh 1.10

## نگاشت به معماری تلگرام اندروید

این پروژه سورس تلگرام را کپی نکرده (حجم چند گیگابایتی، Java/Views و MTProto)؛ در عوض الگوهای رابط و تعامل تلگرام روی Kotlin/Compose بازپیاده‌سازی شده‌اند:

| مفهوم تلگرام | پیاده‌سازی xArt Sh |
|---|---|
| Chat list (DialogsActivity) | `ChatsScreen` — لیست یکپارچه همه حساب‌ها |
| Chat screen (ChatActivity) | `ChatScreen` — حباب‌ها، ریپلای، منوی نگه‌داشتن، Quick Messages به‌جای ایموجی |
| Profile (ProfileActivity) | `ContactProfileScreen` / `MyProfileScreen` |
| Settings (ProfileActivity sections) | `SettingsScreen` |
| Account switching | `ActiveAccountAvatar` + `AccountSwitcherSheet` در گوشه بالا + `AccountManager` (بدون سقف حساب) |
| Theme engine | `XArtTheme` (تیره پریمیوم) |
| Notifications | `NotificationHelper` + deep link |
| MTProto (حذف) | `IranLmsShadClient` (IranLMS v6) — هیچ اتصالی به تلگرام نیست |
| Emoji panel → Quick Messages | `ChatScreen.showQuick` + `applyQuickTemplate` |
| Phone numbers | `PhonesScreen` + `PreferencesStore.phoneSource` |

## ساختار ماژول‌ها

```
app/src/main/java/com/xart/sh/manager/
├── MainActivity.kt          # ناوبری سه‌بخشی + deep link
├── XArtApp.kt               # کانتینر وابستگی‌ها
├── core/                    # DigitNormalizer, PhoneDetector, AppResult
├── data/                    # مدل‌ها + Room (accounts/chats/messages/templates)
├── security/                # SecureStore (Keystore) + TwoStepVault
├── shad/                    # IranLMS v6: transport, crypto, client, errors
├── accounts/                # AccountManager — نشست‌های مستقل نامحدود
├── messaging/               # MessagingRepository — لایه حساب‌آگاه
├── notifications/           # اعلان‌ها + SyncWorker
├── ui/                      # theme, components, screens
└── docs/                    # TELEGRAM_X_UI_AUDIT, ADAPTER_MAPPING, DEPENDENCY_AUDIT, ACCEPTANCE_TEST
```

## اصول کلیدی

- **هویت گفتگو** = `accountId + shadGuid`؛ هرگز ادغام بین حساب‌ها.
- **ارسال همیشه از حساب مالک گفتگو** انجام می‌شود.
- **بایگانی ≠ حذف**: فقط ستون `archive` تغییر می‌کند.
- **متن اصلی پیام هرگز بازنویسی نمی‌شود**؛ فقط نمایش نرمال‌سازی می‌شود.
- **هیچ عملیاتی جعل نمی‌شود**: خطای سرور همان‌طور که هست نمایش داده می‌شود.


---

## معماری نسخه ۱.۱۰ (رابط Telegram X به‌عنوان رابط اصلی)

`Telegram X UI → Shad Adapter → Existing Shad Engine → Real Shad Servers`

### لایه‌ها

1. **UI (`app/src/main/java/com/xart/sh/manager/tgx/`)** — رابط Telegram X بازنویسی‌شده:
   - `TgxEntry.kt` (`TgxApp`) میزبان تک‌اکتیویتی، NavHost بدون Bottom Navigation، همپوشانی منوی کناری، Deep Link اعلان.
   - `TgxChatsScreen.kt` صفحه اصلی؛ `TgxDrawer.kt` منوی کناری؛ `TgxChatScreen.kt` صفحه گفتگو؛ `TgxQuickMessagesSheet.kt`؛ `TgxContactsScreen.kt`؛ `TgxSettingsScreen.kt`؛ `TgxTheme.kt`.
   - **هیچ صفحه‌ای مستقیماً با شبکه/پروتکل کار نمی‌کند.** فایل‌های `ui/screens/ChatsScreen.kt` و `ChatScreen.kt` قدیمی با `@Deprecated` از مسیر اجرا خارج شده‌اند و در `MainActivity`/`TgxApp` استفاده نمی‌شوند.
2. **Adapter (`tgx/ShadUiAdapter.kt`)** — فقط نگاشت مدل: `ShadAccount→UiAccount`, `Chat→UiChat`, `Message→UiMessage(MessageStatus→UiDelivery)`، `expandQuickTemplate()` برای ۸ متغیر. بدون منطق شبکه، بدون جعل داده.
3. **Engine (`shad/`, `accounts/`, `messaging/`, `data/`, `security/`, `notifications/`)** — موتور واقعی شاد بدون بازنویسی؛ تنها افزودنی‌ها: `ChatDao.observeById`، `MessagingRepository.observeChat`، `savedMessagesChat()`، `syncSavedMessages()`.
4. **Servers** — `shgetdcmess.iranlms.ir`, `shadmessenger{125,152,180}.iranlms.ir`, `web.shad.ir`, `shstorage…` (فقط در `shad/`؛ هیچ endpoint تلگرامی وجود ندارد).

### جریان یک ارسال واقعی (اثبات سرتاسری)

`TgxChatScreen.sendText` → `MessagingRepository.sendText(chatId, text)` → حساب مالک از `chat.accountId` → `AccountManager.clientFor(account)` → `IranLmsShadClient.sendMessage(chat.shadGuid, …)` → سرور شاد → `Message` محلی از SENDING به SENT/FAILED به‌روزرسانی می‌شود → Room `observeMessages(chatId)` → `ShadUiAdapter.message` → حباب با تیک واقعی.

### جریان دریافت و اعلان

`SyncWorker`/`syncAllAccounts` → `getChats`/`getChatUpdates`/`getMessages` → Room (`chats`, `messages`) → `observeChats` → `ShadUiAdapter.chat` → `TgxChatsScreen`؛ پیام تازه → `notifyFreshIncoming` → `NotificationHelper` (به‌جز گفتگوی باز در `OpenChatTracker`، چت بی‌صدا و بک‌لاگ اول) → لمس اعلان → `xartsh://chat/{accountId}/{chatGuid}` → `TgxChatScreen`.

### چنداکانتی

- تعداد حساب نامحدود؛ هر حساب `ShadService` مستقل، نشست رمزنگاری‌شده مستقل و خطای مستقل دارد.
- شناسه گفتگو `accountId:shadGuid` است؛ گفتگوهای هم‌شناسه در حساب‌های مختلف هرگز ادغام نمی‌شوند.
- سوئیچ حساب (`AccountManager.setActive`) فقط `isActive` را عوض می‌کند و هیچ نشستی را قطع نمی‌کند.
- همه گفتگوهای همه حساب‌ها در یک لیست مشترک (`observeChats(Archive.MAIN)` مرتب بر `lastMessageAt`) هستند؛ ارسال همیشه از `chat.accountId` انجام می‌شود.
