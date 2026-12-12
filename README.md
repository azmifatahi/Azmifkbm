# HidBridge — هيد بريدج 🎹🖱️📺

تطبيق أندرويد (Kotlin + Jetpack Compose) يحوّل هاتفك إلى:

- **كيبورد بلوتوث** (عربي/إنجليزي) — بدون أي تثبيت على الجهاز المستقبل
- **ماوس / لوحة لمس** بأزرار يمين ويسار وتمرير
- **ريموت تلفاز شامل** (أسهم، OK، رجوع، رئيسية، قائمة، صوت، تشغيل/إيقاف)
- **محرك اختصارات نصوص (Text-Expander)** بواجهة اقتراحات فورية

يعمل مع **Windows / macOS / Linux** (عبر Bluetooth HID) و**Android TV / Google TV / Smart TVs**
(بلوتوث HID أو بروتوكول `Android TV Remote v2` عبر الواي فاي) — **Zero-Install**: لا يُثبَّت أي
برنامج أو سيرفر وسيط على الجهاز المستقبل أبداً.

---

## المعمارية

```
app/src/main/java/com/hidbridge/app/
├── hid/            مصفوفة HID Descriptor + محوّل الحروف HidKeymapTranslator
│                   + طابور الإرسال غير المتزامن KeystrokeQueue (10 مللي ثانية بين الحروف)
├── transport/      InputTransportManager (واجهة موحدة)
│                   ├── BluetoothHidTransport   → BluetoothHidDevice (Composite HID)
│                   └── WifiZeroInstallTransport→ TV protocol + متصفح الجسر
├── wifi/           POLO pairing + protobuf يدوي (ProtoCodec) + اكتشاف mDNS + هوية TLS
├── bridge/         LocalBridgeServer (Ktor CIO + WebSocket) — صفحة ويب محلية للابتوب
├── data/           Room (SnippetEntity/Dao/Repository) + تصدير/استيراد JSON
├── update/         AppUpdater — تحديث تلقائي من GitHub Releases
├── ui/             Material 3 + Glassmorphism + وضع ليلي/نهاري
└── MainViewModel   مصدر الحقيقة الوحيد + إغلاق كل الموارد في onCleared()
```

### 1) وضع البلوتوث (الأساسي — بدون تثبيت)

الهاتف يسجّل نفسه كجهاز **Composite HID** (كلس صناعي `SUBCLASS1_COMBO = 0xC0`) بثلاثة
تقارير:

| Report ID | الجهاز | الحجم |
|---|---|---|
| 1 | كيبورد (موديفاير Shift/Ctrl/Alt/Win + 6 مفاتيح) | 8 بايت |
| 2 | ماوس (X, Y نسبي + أزرار + عجلة) | 4 بايت |
| 3 | Consumer Control (صوت/وسائط/AC Home/قناة/إضاءة/طاقة/معلومات/مصدر/إعدادات) | 4 بايت (32 بت) |

أسهم التحكم و OK و Back و Home تُرسل عبر تقرير الكيبورد بالاستخدامات القياسية
(هذا ما تفعله أجهزة الريموت التجارية وتعمل على كل الأنظمة).

- **العربية**: جدول `HidKeymapTranslator` يطابق تخطيط **Arabic 101** حرفياً
  (Q→ض … B→لا، طبقة Shift بالتشكيل والهمزات والـ ، ؛ ؟).
- **زر لغة الجهاز المستقبل**: عند التبديل يُرسل `Alt+Shift` تلقائياً (قابل للإيقاف).
- **منع ضياع الحروف**: كل تقرير يمرّ عبر `KeystrokeQueue` (Channel كوروتينات) بفاصل
  10 مللي ثا ث قابل للتعديل — لا تداخل ولا حروف مفقودة في النصوص الطويلة.
- **إغلاق آمن**: `release()` يُنفَّذ من `onCleared()` (.unregisterApp + closeProfileProxy +
  unregisterReceiver + إغلاق الـ Queue).
- **اتصال يعود تلقائياً**: آخر جهاز موصول يُحفظ ويُستعاد عند فتح التطبيق، وعند سقوط
  الاتصال المفاجئ يُعاد الاتصال تلقائياً بانتظار متصاعد (1.5s → 9s، بحد6 محاولات) —
  والقطع اليدوي لا يُعيد الاتصال أبداً.
- **ماوس سلس**: حركات المؤشر تتجاوز طابور المفاتيح وتُجمَّع في تقرير واحد ~120 مرة/ثانية
  (مع الاحتفاظ بالكسور العشرية) — لا تأخير ولا "ثقل" حتى أثناء الكتابة، ووضع التلفاز
  يضغط نقرات الـ D-pad المتسارعة بفاصل50 مللي ثا.

### 2) وضع الواي فاي (Zero-Install)

**للتلفاز:** اكتشاف mDNS لخدمة `_androidtvremote2._tcp` (مع MulticastLock)، ثم:

- اقتران POLO على منفذ **6467** (TLS + شهادة ذاتية RSA-2048): التلفاز يعرض رمزاً سداسياً
  hex، والتطبيق يثبت رؤيته بـ
  `SHA-256(clientN ‖ clientE ‖ serverN ‖ serverE ‖ code[2:])` (البادئة تُفحص محلياً
  لالتقاط الأخطاء الإملائية) — مطابق لمرجع `tronikos/androidtvremote2`.
- تحكم على منفذ **6466**: تأطير protobuf بطول varint + لمحة `RemoteConfigure` /
  `RemoteSetActive` + ردّ على `RemotePingRequest` (كل ~5 ثوانٍ) + `RemoteKeyInject`
  بأكواد Android + إدخال نصوص عبر `RemoteImeBatchEdit`.
- تثبيت شهادة التلفاز (Pinning) — أي تغيير يطلب إعادة اقتران.

**للابتوب بدون تثبيت:** جسر محلي مدمج (Ktor CIO) يعمل داخل التطبيق:

```
http://<ip-الهاتف>:8765   ← افتحه في متصفح اللابتوب
```

صفحة تعرض حالة الاتصال حيّة + كل نص يُرسل من الهاتف يظهر فيها مع زر نسخ واحد.

---

## الواجهة (Jetpack Compose + Material 3)

| القسم | المحتوى |
|---|---|
| **الاتصال** | تبديل بلوتوث/واي فاي، شارة حالة (متصل/جاري البحث/غير متصل)، قائمة أجهزة بأيقونة نوعها، زر وضع الاقتران (Discoverable)، حوار رمز الاقتران، بانر التحديث |
| **الكيبورد** | لوحة ثنائية اللغة (QWERTY / العربية 101) + رموز، حقل الكتابة، **شريط اقتراحات فوري** (اكتب حرفين → الاختصار يظهر فوق الكيبورد؛ المسافة أو اللمس تُرسل النص الكامل دفعة واحدة)، زر إرسال لغة الجهاز المستقبل |
| **اللمس** | سطح لمس كبير: سحب = تحريك، نقرة = يمين الفأرة، إصبعان نقرة = يمين، إشبعان سحب = تمرير، شريط حساسية + زرّا نقر يسار/يمين مع اهتزاز |
| **الريموت** | لوحة أسهم دائرية + OK في المنتصف، رجوع/رئيسية/قائمة، صوت+/كتم/صوت−، تشغيل/إيقاف/التالي/السابق، قناة±/إضاءة±، مصدر/دليل/معلومات/طاقة/إعدادات — المصدر والطاقة والمعلومات والإعدادات تعمل في الوضعين (بلوتوث عبر Consumer HID)، والدليل في وضع الواي فاي |
| **الاختصارات** | إضافة/تعديل/حذف/بحث، اختصار من 1–3 أحرف، تصدير واستيراد JSON |

الوضع الليلي والنهاري تلقائيان، والتصميم زجاجي (Glassmorphism) بحدود شفافة وخلفيات متدرجة.

---

## تحديث تلقائي للتطبيق (GitHub Actions)

### خطوة البناء — `.github/workflows/build.yml`
يُصرِّف المشروع مع كل push/PR (assembleDebug) ويرفع الـ APK كـ artifact.

### خطوة الإصدار — `.github/workflows/release.yml`
اضغط **Tags → New tag: `v1.1.0`** وادفعه:

```bash
git tag v1.1.0
git push origin v1.1.0
```

تقوم العملية تلقائياً بـ:
1. ختم `VERSION_NAME=1.1.0` و `VERSION_CODE` المحسوب في `gradle.properties`
2. بناء APK موقّع (`assembleRelease`)
3. إنشاء **GitHub Release** مرفق به `HidBridge-v1.1.0.apk`

أو شغّل اليدوي: **Actions → Release APK → Run workflow → version: 1.1.0**.

### التحديث داخل التطبيق — `AppUpdater`
- يفحص `releases/latest` عند كل تشغيل (تلقائياً)
- يقارن الإصدارات (v1.1.0 > 1.0.9)
- يعرض بانر مع ملاحظات الإصدار → **تحديث الآن** → تحميل بمؤشر تقدم → تثبيت النظام
- **التوقيع ثابت** في كل الإصدارات (مفتاح `keystore/release.p12` المُرفق) لذا التثبيت
  يتم فوق النسخة القديمة بدون فقدان البيانات

### التوقيع (مهم)
الإصدار مستخدم `keystore/release.p12` (كلمة السر `hidbridge` / alias `release`)
الموجود في المستودع ليبقى التوقيع متطابقاً بين كل الإصدارات — هذا شرط عمل
التحديث التلقائي. **لإنتاج حقيقي:** أنشئ مفتاحك الخاص واجعله أسراراً في المستودع:

| Secret | القيمة |
|---|---|
| `KEYSTORE_B64` | `base64 -w0 my.keystore` (JKS) |
| `KEYSTORE_PASSWORD` | كلمة سر المخزن |
| `KEY_ALIAS` | اسم الـ alias |
| `KEY_PASSWORD` | كلمة سر المفتاح |

---

## البناء محلياً

المتطلبات: JDK 17 + Android SDK (platform 35).

```bash
# بدون Gradle wrapper مرفق — استخدم Gradle 8.7+
gradle :app:assembleDebug      # نسخة تجريبية (com.hidbridge.app.debug)
gradle :app:assembleRelease    # نسخة إصدار موقّعة
```

افتح المشروع في Android Studio مباشرة — كل شيء كود Kotlin جاهز بلا خطوات إضافية.

---

## الأذونات

| الأذونات | السبب |
|---|---|
| `BLUETOOTH_CONNECT/SCAN/ADVERTISE` (12+) وما سبقها | تسجيل جهاز HID + الاكتشاف |
| `ACCESS_FINE_LOCATION` (≤ 11) | شرط نظامي للاكتشاف في الإصدارات القديمة |
| `INTERNET` + `ACCESS_WIFI_STATE` | اكتشاف mDNS + جسر الويب + فحص التحديث |
| `REQUEST_INSTALL_PACKAGES` | تثبيت التحديث المُحمَّل |
| `POST_NOTIFICATIONS` | تنبيهات التحديث |

---

## مراجع البروتوكولات

- HID Report Descriptor: USB HID 1.11 + Bluetooth HID Profile (Report IDs 1/2/3)
- تخطيط العربية: Arabic 101 القياسي (Windows/macOS/Linux/Android)
- Android TV Remote v2: منقول عن `tronikos/androidtvremote2` (المكتبة المستخدمة في
  Home Assistant) و `google-tv-pairing-protocol` — `polo.proto` + `remotemessage.proto`
- اكتشاف الخدمات: DNS-SD `_androidtvremote2._tcp`

## الرخصة

MIT
