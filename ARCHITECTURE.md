# Architecture — xArt Sh 1.05

## نگاشت به معماری تلگرام اندروید

این پروژه سورس تلگرام را کپی نکرده (حجم چند گیگابایتی، Java/Views و MTProto)؛ در عوض الگوهای رابط و تعامل تلگرام روی Kotlin/Compose بازپیاده‌سازی شده‌اند:

| مفهوم تلگرام | پیاده‌سازی xArt Sh |
|---|---|
| Chat list (DialogsActivity) | `ChatsScreen` — لیست یکپارچه همه حساب‌ها |
| Chat screen (ChatActivity) | `ChatScreen` — حباب‌ها، ریپلای، منوی نگه‌داشتن |
| Profile (ProfileActivity) | `ContactProfileScreen` / `MyProfileScreen` |
| Settings (ProfileActivity sections) | `SettingsScreen` |
| Account switching | `AccountsScreen` + `AccountManager` (بدون سقف ۳ حساب) |
| Theme engine | `XArtTheme` (تیره پریمیوم) |
| Notifications | `NotificationHelper` + deep link |
| MTProto (حذف) | `IranLmsShadClient` (IranLMS v6) — هیچ اتصالی به تلگرام نیست |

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
└── ui/                      # theme, components, screens
```

## اصول کلیدی

- **هویت گفتگو** = `accountId + shadGuid`؛ هرگز ادغام بین حساب‌ها.
- **ارسال همیشه از حساب مالک گفتگو** انجام می‌شود.
- **بایگانی ≠ حذف**: فقط ستون `archive` تغییر می‌کند.
- **متن اصلی پیام هرگز بازنویسی نمی‌شود**؛ فقط نمایش نرمال‌سازی می‌شود.
- **هیچ عملیاتی جعل نمی‌شود**: خطای سرور همان‌طور که هست نمایش داده می‌شود.
