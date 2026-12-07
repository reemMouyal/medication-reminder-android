# תוכנית בדיקות

## Unit

- חישוב occurrence לפני/בדיוק בשעת התזכורת, תאריך, midnight, leap day ו־DST.
- חלון שליחת watchdog: אישור לא נשלח לפני מועד התזכורת, או לאחר expiry/המחזור הבא.
- בדיקת URL: HTTPS, host ו־UUID מדויקים בלבד; לדחות query, fragment, credentials, path נוסף ו־host אחר.
- אישור חוזר, שני משבצות חופפות, help ואז confirm, confirm ואז help, שינוי גרסה ושינוי שעון.
- תוצאות HTTP: success, 429, 5xx, timeout, 4xx, TLS, redirect וניתוק.

## Integration / device

- Room transaction עבור confirmation + outbox, duplicate confirmation, process death בין commit ל־enqueue, database full, migrations.
- Compose RTL, font מוגדל, TalkBack, touch targets, phone portrait/landscape.
- exact alarm, channel, הרשאות notifications/full-screen, camera cancellation/storage failure, app-private photo cleanup.
- lock screen, Doze, battery saver, force-stop, reboot, pre-first-unlock, timezone change ושינוי הרשאות.

## Provider sandbox

- בדיקת `new/unarmed`, UP, DOWN, recovery, failure/help, 429, duplicate, late confirmation, timezone/grace ו־consecutive missed cycles.
- ודאו ש־Telegram ו־email פועלים על מכשירי המשפחה והודעה חדשה אינה נבלעת כשה־check נשאר DOWN.
- בדיקות provider אמיתיות נעשות רק אחרי הסכמה, עם sandbox ועם בני המשפחה שקיבלו מראש הודעה על בדיקה.

בדיקות שעלולות לייצר התראות למשפחה, להשתמש בפרטי production או להתקין במכשיר המטופל אינן חלק מבדיקות אוטומטיות.
