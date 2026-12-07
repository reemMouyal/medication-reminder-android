# תזכורת תרופות

[הורדת APK לאנדרואיד](https://github.com/reemMouyal/medication-reminder-android/releases/download/v0.1.0/medication-reminder-debug.apk)

גרסה 0.1.0 נועדה לבדיקת התקנה והתראות עם תזכורת דמה. בדיקות במכשיר וחיבור חי להתראות המשפחה עדיין נדרשים.

אפליקציית Android מקומית בעברית לניהול תזכורות ואישור עצמי. האישור מתעד דיווח של המשתמש; הוא אינו הוכחה לנטילה ואינו המלצה רפואית. אין כאן חשבון משתמש, שרת, Firebase, NAS, תמונות בענן או גישה של בני משפחה לאפליקציה.

## מה יש בגרסת ה־MVP

- תזכורות חוזרות לפי שעה באזור הזמן `Asia/Jerusalem`, עם התראה מערכתית ואפשרות נודניק.
- אישור מפורש בכפתור או צילום חדש שנשמר בתיקייה הפרטית של האפליקציה.
- מסך היום והיסטוריה מקומית; מצב נטילה ומצב שליחת אות ניטור מוצגים כמושגים נפרדים.
- כתובת Healthchecks.io ייחודית לכל תזכורת, שמתקבלת ידנית ומוצפנת ב־Android Keystore.
- אות HTTPS ריק דרך WorkManager; בלי שליחת שם או פרטי תרופה. אין כתובת production מובנית.
- בדיקת כתובת מגבילה ל־`https://hc-ping.com/<UUID>` בלבד.

הוספת תזכורת אינה מפעילה אימות של שירות ההתראות. האפליקציה אינה יכולה לוודא את ההגדרות בלוח Healthchecks או את קבלת Telegram/מייל. יש להשאיר את המצב כלא מאומת עד שבני המשפחה בודקים זאת ידנית.

## בנייה

נדרש JDK מלא (הבנייה בענן השתמשה ב־JDK 21), Android SDK Platform 37.0 ו־Gradle Wrapper. ב־Linux/macOS:

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
./gradlew lintDebug
```

ה־APK אם נבנה נמצא ב־`app/build/outputs/apk/debug/app-debug.apk`. כדי לבנות במכשיר פיזי, התקינו דרך Android Studio או השתמשו ב־`adb install -r app/build/outputs/apk/debug/app-debug.apk`. יש לבדוק הרשאות, צליל, מסך נעול, Doze ויצרן המכשיר לפני שימוש.

תוצאות הבנייה והבדיקות נמצאות ב־[`docs/test-results.md`](docs/test-results.md). בדיקות התראה במסך נעול, צלצול ופעולה ברקע דורשות טלפון.

## הגדרת המשפחה

ראו [`docs/family-setup.md`](docs/family-setup.md), כולל הגדרת checks נפרדים, Telegram ומייל בדיקות. אל תכניסו כתובות אמיתיות עד שהמשפחה מוכנה לבצע בדיקת sandbox; אין להעלות secrets ל־Git.

## הפצה חתומה

ה־debug APK אינו מתאים להפצה קבועה. צרו מפתח חתימה במחשב שבשליטת בעל המכשיר, שמרו אותו מחוץ למאגר ובצעו חתימת release מקומית דרך Android Studio/Gradle. לא נוצר או נשמר מפתח חתימה בפרויקט.
