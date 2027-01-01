# OCR أسماء سجل الرصد — القرار والعقد

آخر تحديث: 2027-01-01. الهدف: رفع صورة سجل رصد ورقي واستخراج **الأسماء
المطبوعة** بترتيبها كاقتراحات لمراجعة يدوية، أوفلاين 100% وبلا INTERNET،
وبلا أي حفظ تلقائي.

## القرار: Tesseract عربي، بشرط قصّ عمود الأسماء ومراجعة إلزامية

Tesseract عملي هنا ولا يضخّم الـAPK تضخيمًا مفرطًا، لكنه ليس قارئ
جداول سحريًا: صفحة سجل كاملة بأعمدة درجات وخط يدوي ستخلط التقسيم.
الصيغة المعتمدة: الواجهة تقصّ **عمود الأسماء** (مع رقم الجلوس إن أمكن)
من الصورة، والمحرك يقرأ العمود، والمحلل ينظف ويرفض العناوين، وبدر
يراجع كل اسم مقابل الصورة قبل أي حفظ. الخط اليدوي (أسماء أو درجات)
خارج النطاق صراحة ويُدخل يدويًا في نفس قائمة المراجعة.

### الأرقام

| البند | الحجم/القيمة | المصدر |
|---|---|---|
| `ara.traineddata` من tessdata_fast 4.1.0 | 1,432,056 بايت (~1.4MB) | مرايا الحزم وبيانات Gentoo |
| `ara.traineddata` من tessdata_best 4.1.0 | 12,603,724 بايت (~12.6MB) | بيانات Gentoo |
| دقة حروف على مسوحات كتب عربية (اختبار مستقل واحد، Tesseract 5.5.4) | best ‏84.0%، القياسي 78.8%، fast ‏78.3% | brasspage.com/tesseract-arabic |
| مكتبة أندرويد | Tesseract4Android 4.9.0 = Tesseract 5.5.1 + Leptonica 1.85، API 21+ | README المشروع |
| زيادة APK من المكتبة | تقدير: تطبيق حقيقي نما 4.1←15.4MB بثلاث معماريات + نموذج إنجليزي 4.1MB؛ مشروعنا arm64 فقط أصلًا (`abiFilters`) فالزيادة المضغوطة المتوقعة ~3–5MB **تقديرية تُقاس في أول CI** | إصدار ScanWright v0.2.0 |
| الأثر على نسختينا (best) | egy ‏177.7MB ← ~193–196MB (داخل سقف 220MB)، lite ‏62.2MB ← ~78–80MB | progress.md + تقدير أعلاه |
| الأثر لو اخترنا fast | يوفّر 11.2MB إضافية مقابل دقة حروف أقل بنحو 6 نقاط في الاختبار أعلاه | حساب |

التوصية: **tessdata_best** افتراضيًا لأن استخراج الأسماء يحدث مرة لكل
فصل والدقة أهم من 11MB داخل السقف، مع إبقاء fast بديلًا جاهزًا (نفس
الكود، تبديل ملف الأصل ورفع `DATA_DIR`). القرار النهائي بعد اختبار A/B
على صورة سجل بدر الفعلية على هاتفه: نسبة الأسماء الصحيحة تمامًا بعد
القص، وزمن القراءة. إن كانت النسبة ضعيفة (<90% تقريبًا) فالمسار اليدوي/
اللصق أسرع من تصحيح قراءة رديئة، ولا يُشحن OCR كوعد كاذب.

تنبيه صدق: رقم 84% على مسوحات كتب، لا على صورة هاتف لجدول مطبوع صغير
بخطوط حدود؛ الدقة الحقيقية على سجل بدر **غير مقيسة بعد**.

### البدائل المرفوضة

- **ML Kit Text Recognition v2**: لا يدعم العربية أصلًا؛ خطوطه الرسمية
  Latin/Chinese/Devanagari/Japanese/Korean فقط (وثائق Google). مرفوض
  مهما كان خفيفًا، ولا يحتاج نقاش تنزيل نموذج.
- **Huawei ML Kit**: العربية في السحابة فقط، والأوفلاين لاتيني/صيني/
  ياباني/كوري؛ يخالف أوفلاين 100%. مرفوض.
- **PP-OCRv5 عربي (ONNX)**: كاشف ~4.83MB + قارئ عربي ~8.0MB + ONNX
  Runtime + معالجة قبل/بعد مكتوبة يدويًا (DBNet/CTC/ترتيب RTL)، Apache-2.0
  ودقة معلنة ~81% على معيارهم. أثقل تنفيذًا وحجمًا من Tesseract هنا؛
  يبقى خطة بديلة إن فشل Tesseract في اختبار الجهاز.
- **tess-two القديم**: مهجور؛ Tesseract4Android هو الفرع المُصان منه.

### التراخيص

Tesseract4Android وTesseract وبيانات tessdata كلها Apache-2.0، وLeptonica
BSD-2-Clause أساسًا، مع libjpeg/libpng برخصهما. عند الدمج تُضاف صفوفها
إلى `LICENSES.md` وتُرفق الإشعارات. المكتبة لا تعلن أذونات مانيفست،
ومانيفستنا يزيل INTERNET صراحة أصلًا؛ يُتحقق بـaapt في CI كالمعتاد.

ملحوظة سلسلة إمداد: Tesseract4Android يُنشر عبر JitPack (يبني من وسم
GitHub) لا Maven Central. نخفف بقصر مستودع JitPack على مجموعة المكتبة
فقط (أدناه) وتثبيت الإصدار، ويُفضَّل تثبيت بصمة الاعتمادية في
`gradle/verification-metadata.xml` عند أول جلب ناجح، كما فُعل مع
بصمات موديلات الصوت. البديل الأقوى (بناء AAR من المصدر كوحدة فرعية)
متاح إن أراد بدر، بكلفة صيانة أعلى.

## ما أُضيف هنا (ملفات جديدة فقط)

- `OcrModels.kt` — `OcrLine/OcrResult/OcrImageRef` نقية بلا android.*.
- `OcrEngine.kt` — واجهة `OcrEngine` + `OcrOutcome` + `ManualOcrEngine`
  (مسار يدوي مكافئ، على نمط KeyboardSpeechEngine).
- `NameLineParser.kt` — نواة التنظيف: ترتيب رأسي بالمواضع، نزع أرقام
  الجلوس/الدرجات/الحدود/اللاتيني، رفض عناوين السجل والأسطر الرقمية،
  تنبيهات (ثقة منخفضة/تكرار/كسر تسلسل/كلمة واحدة/سطر طويل). لا حذف
  بالثقة، لا حذف مكرر، لا تصحيح تخميني.
- `NameReview.kt` — `NameReviewSession` غير القابلة للتعديل في مكانها:
  `edit/remove/add/move/validate/canConfirm` و
  `namesForSaveAfterUserConfirmation()`. لا تعرف قاعدة البيانات.
- `TesseractOcrEngine.kt` — التنفيذ الفعلي (PSM_SINGLE_BLOCK لعمود
  مقصوص، أسطر بثقة وموضع عبر ResultIterator، نسخ ذري لبيانات اللغة).
- اختبارات: `app/src/test/java/com/rasd/assistant/ocr/` (محلل + مراجعة).

⚠ **`TesseractOcrEngine.kt` يكسر التجميع حتى تُضاف الاعتمادية والأصل
أدناه.** بقية الملفات تُجمَّع وتُختبر وحدها. لا يُدمج هذا المجلد وحده
دون خطوات الدمج، أو يُستبعد ملف المحرك مؤقتًا إن أُريد دمج النواة أولًا.

## خطوات الدمج المطلوبة خارج هذا المجلد (لم تُنفذ هنا عمدًا)

1. `settings.gradle.kts` داخل `dependencyResolutionManagement.repositories`:
   ```kotlin
   maven {
       url = uri("https://jitpack.io")
       content { includeGroup("cz.adaptech.tesseract4android") }
   }
   ```
2. `app/build.gradle.kts` داخل `dependencies`:
   ```kotlin
   // OCR أسماء مطبوعة أوفلاين؛ بلا أذونات، والمانيفست يزيل INTERNET أصلًا.
   implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
   ```
   (المتغير القياسي أحادي الخيط؛ لا حاجة OpenMP لعمود أسماء واحد.
   `abiFilters arm64-v8a` القائم يمنع تضخم المعماريات الأخرى.)
3. الأصل: `ara.traineddata` من tessdata_best وسم 4.1.0 يوضع في
   `app/src/main/assets/tessdata/ara.traineddata` (12,603,724 بايت)،
   وتُثبَّت بصمته SHA256 عند الجلب في قفل الموديلات/CI — لا بصمة
   مخترعة هنا. عند تبديله بـfast ارفع `TesseractOcrEngine.DATA_DIR`.
4. تحديث `LICENSES.md` و`KNOWN_LIMITS.md` (حدود الخط اليدوي والقص).
5. إن استُخدمت كاميرا داخل التطبيق: إضافة `cache-path ocr/` إلى
   `res/xml/file_paths.xml`. منتقي صور النظام (Photo Picker) لا يحتاج
   إذنًا ولا هذا التعديل، وهو الأبسط للإصدار الأول.
6. تحقق أول CI: تجميع، اختبارات، حجم APK الفعلي لكل flavor، aapt
   بلا INTERNET، وقواعد R8 للـJNI إن لزمت
   (`-keep class com.googlecode.tesseract.** { *; }` عند الحاجة فقط).
7. اختبار جهاز على Infinix HOT 60 Pro بصورة سجل بدر: دقة أسماء بعد
   القص (best مقابل fast)، الزمن، وسلوك صورة مائلة/إضاءة ضعيفة.

## عقد الواجهة (UI/ViewModel)

1. اختيار صورة (منتقي نظام) أو تصوير، ثم **شاشة قصّ** بإطار إرشادي
   «قصّ عمود الأسماء فقط» مع تدوير؛ الصورة الكاملة بلا قص مسار متدهور
   يُحذَّر منه لا يُمنع.
2. حفظ المقصوصة في `cacheDir/ocr/` وتمرير مسارها إلى
   `engine.recognize(path)` من خيط خلفي (Dispatchers.Default/IO) مع
   مؤشر تقدم وإلغاء واجهة (المحرك حاجب؛ الإلغاء يتجاهل النتيجة).
3. النجاح ← `NameReviewSession.fromOcr(imageRef, result)`؛ الفشل أو
   اختيار يدوي ← `NameReviewSession.manual(imageRef)` أو لصق نص
   `fromText(...)` (مسار اللصق القائم في StudentsScreen يبقى بديلًا).
4. شاشة مراجعة: الصورة المقصوصة أعلى/بجوار القائمة، كل سطر قابل
   للتحرير مع شارات تنبيه (ثقة منخفضة/مكرر/كسر تسلسل)، حذف/إضافة في
   الموضع/نقل، وعدد الأسطر المرفوضة كعناوين/أرقام قابل للعرض.
5. زر «حفظ الأسماء» مفعّل فقط عند `session.canConfirm`، وبعد تأكيد
   صريح بعدد الأسماء والفصل المستهدف:
   `repository.addStudentsBulk(classId, session.namesForSaveAfterUserConfirmation())`
   فيأخذ رقم جلوس تسلسليًا بترتيب القائمة بعد آخر طالب موجود — انتبه:
   الإضافة لفصل فيه طلاب تُلحق بهم لا تستبدلهم، والواجهة تقول ذلك.
6. بعد الحفظ أو الإلغاء: حذف صورة الكاش المؤقتة. لا حفظ تلقائي عند
   نجاح OCR أو إغلاق الشاشة أو أي مؤقّت، أبدًا.

## مصادر

- Tesseract4Android (إصدار/مكونات/API): https://github.com/adaptech-cz/Tesseract4Android
- أحجام tessdata_fast/best وترخيص البيانات: https://github.com/tesseract-ocr/tessdata_best وبيانات حزم Gentoo للملفين
- اختبار دقة عربي مستقل: https://brasspage.com/tesseract-arabic/
- لغات ML Kit الرسمية: https://developers.google.com/ml-kit/vision/text-recognition/v2/languages
- أثر حجم تطبيق حقيقي: https://github.com/Plainwright/scanwright/releases/tag/v0.2.0
- PP-OCRv5 عربي (أحجام/دقة معلنة): https://www.paddleocr.ai/main/en/version3.x/module_usage/text_recognition.html
