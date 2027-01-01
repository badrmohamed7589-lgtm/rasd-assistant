# تقرير اختبار مساعد الرصد الصوتي v1.0.0

| البند | الطريقة | النتيجة | الدليل |
|---|---|---|---|
| اختبارات وحدة (85) | GitHub Actions testEgyReleaseUnitTest/testLiteReleaseUnitTest | ناجحة | تشغيل 53132790999 و53133438765 |
| بناء egy/lite وتوقيع | CI assemble + apksigner verify | ناجح | تشغيل 53133438765 |
| غياب إذن INTERNET | aapt dump permissions في CI مع فشل تلقائي لو وُجد | ناجح: RECORD_AUDIO فقط من أذونات التطبيق + أذونات WorkManager | لوج تشغيل 53133438765 |
| بصمات الموديلات | تنزيل CI وSHA256 | مثبتة في models.lock.json | تشغيل 53131282026 |
| حجم egy | Release asset | 177,695,350 بايت | SHA256 f3009bd7676940a9beda6595ed17ede48af7a5d42a7d3947057e5e2e095effa7 |
| حجم lite | Release asset | 62,193,289 بايت | SHA256 279e2450f5391a01541fb8feac392a42e24283e7a7da2689f6e30a3b31bff08d |
| اختبار جهاز حقيقي | — | لم يُنفّذ | يختبره بدر على Infinix HOT 60 Pro |
| دقة/سرعة التعرف الصوتي | — | لم يُنفّذ | قياس بعد التثبيت بأوامر حقيقية |
| TTS عربي وإملاء على الجهاز | — | لم يُنفّذ | ضمن قبول المستخدم |
