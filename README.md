# CIB Card Tracker (Android Kotlin + Jetpack Compose)

تطبيق أندرويد **Offline 100%** لتتبع مصاريف كروت CIB تلقائياً من رسائل الـ SMS، مع واجهة عربية (RTL) لعرض المصاريف بالبند، ومحلل ملفات PDF لتوقع مديونية كشف حساب الشهر.

## أسهل طريقة لعمل ملف الـ APK (من غير Android Studio)
1. اعمل Repository جديد (يفضل **Private**) على [GitHub](https://github.com/new).
2. ارفع محتويات الفولدر ده على الـ Repo (بما فيها فولدر `.github/workflows/build-apk.yml`).
3. ادخل على تبويب **Actions** في GitHub ← هتلاقي Workflow شغال اسمه **Build CIB Card Tracker APK**.
4. بعد دقيقتين تقريباً، افتح الـ Run وانزل لتحت عند **Artifacts** وحمّل **`CIBCardTracker-debug-apk`** وفك الضغط هتلاقي **`app-debug.apk`** جاهز للتثبيت على موبايلك الشاومي!

## إعدادات شاومي (MIUI / HyperOS) بعد تثبيت الـ APK
1. افتح **App Info** للتطبيق ← التلات نقط فوق يمين ← **Allow restricted settings** (مطلوب في أندرويد 13+ عشان صلاحية الـ SMS).
2. من **Permissions** ← فعّل **SMS** و**Notifications**.
3. من **Other permissions** ← فعّل **Service SMS** و**Start in background**.
4. فعّل **Autostart** وخلي **Battery saver** على **No restrictions**.
5. افتح التطبيق واضغط زرار **استيراد رسائل CIB** عشان يسحبلك كل رسائل الشهر الحالي فوراً.
