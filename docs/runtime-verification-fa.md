# شواهد اجرای بررسی

تاریخ بررسی: ۱۲ دسامبر ۲۰۲۶، timezone کاربر `Asia/Tehran`. کد مبنا `977f1bb`؛ پیش از بررسی working tree تغییر ثبت‌نشده نداشت. نتایج جدول‌های زیر به کد **پیش از اصلاح** مربوط‌اند. پس از ثبت این نتایج، مسیر create اصلاح و تست integration اضافه شد؛ `pom.xml`، `application.yml` و `dc.yml` تغییر نکرده‌اند.

## محیط و نسخه‌های resolve‌شده

این مقادیر از Java و classpath واقعی اجرای Surefire خوانده شدند؛ صرفاً حدس از نسخهٔ parent نیستند.

| مؤلفه | نسخه |
|---|---|
| Java | OpenJDK / JetBrains Runtime 21.0.7 |
| Maven wrapper distribution | 3.9.7 |
| Spring Boot | 3.3.3 |
| Hibernate ORM | 6.5.2.Final |
| Spring Kafka | 3.2.3 |
| Kafka clients | 3.7.1 |
| H2 | 2.2.224 |
| Jackson databind | 2.17.2 |
| Tomcat embed | 10.1.28 |

## اجرای تست‌های موجود

پس از اصلاح create، دستور `./mvnw -q -Dtest=CreateAccountIntegrationTest test` با **۲ تست موفق** اجرا شد. تست نخست مسیر HTTP را با MockMvc و H2 بررسی می‌کند و سپس با SQL اتصال حساب به مشتری ذخیره‌شده را تأیید می‌کند. تست دوم بررسی می‌کند در صورت نامعتبر بودن نوع حساب، مشتری جدید rollback می‌شود. اجرای زیر نتیجهٔ مجموعهٔ قبلی و پیش از اصلاح است؛ کل مجموعه بعد از اصلاح دوباره اجرا نشده است.

دستور: `./mvnw test`

نتیجهٔ این نوبت: **۵ تست، ۴ failure، صفر error، صفر skipped؛ BUILD FAILURE**. گزارش خام در `target/surefire-reports/` تولید شد. این پوشه build output و gitignored است؛ این سند نتیجهٔ پایدار بررسی را نگه می‌دارد.

| تست | نتیجه | تفسیر |
|---|---|---|
| `givenCustomerWithNoTransaction_whenInquiryAccountBalanceMoreThanLimitCountPerDay_thenThrowException` | انتظار ۵۰٬۰۰۰، واقعی ۱۵۰٬۰۰۰ | برخلاف نام تست، جمع موجودی را بررسی می‌کند؛ جهت برداشت لحاظ نمی‌شود |
| `givenTransactionQuery_whenInquiryTransactionList_thenReturnCorrectQueriedList` | انتظار ۷۵٬۰۰۰، واقعی صفر | متد سرویس همیشه لیست خالی برمی‌گرداند؛ خود انتظار ۷۵٬۰۰۰ هم با فیلترهای ورودی تست نیاز به بازبینی دارد |
| `testRateLimitResetsForDifferentCustomer` | انتظار ۴۲۹، واقعی ۲۰۰ | درخواست ششم به‌خاطر شرط `counter > 5` مجاز است |
| `testRateLimit` | انتظار ۲۰۰، واقعی ۴۲۹ | map ایستا بین تست‌ها پاک نشده؛ نتیجه به ترتیب/وضعیت مشترک وابسته است |
| `testRateLimitUnderConcurrentRequests` | pass در این اجرا | اثبات صحت نیست: شمارندهٔ تست غیراتمی است، صفر موفقیت هم شرط `<=5` را پاس می‌کند و state مشترک است |

پس تعداد failure تست‌های rate limit ممکن است در اجراهای دیگر متفاوت باشد؛ عیب مشترک state و ضعف تست ثابت است. این یک اجرای ثبت‌شده است، نه ادعای deterministic بودن تمام شکست‌ها.

## آزمایش HTTP واقعی پیش از اصلاح ساخت حساب

برنامه با همان classpath کامپایل‌شده و تنظیمات اصلی اجرا شد؛ فقط `server.port=18080` و `server.address=127.0.0.1` برای instance آزمایش override شد. دیتابیس H2 تازه و داخل همان JVM بود؛ هیچ دادهٔ واقعی وارد نشد. برنامه پس از آزمایش متوقف شد.

Tomcat در log مسیر context را `/wallet` ثبت کرد؛ slash انتهایی مقدار `/wallet/` را normalize می‌کند. در نتیجه prefix واقعی endpointهای کنترلر `/wallet/wallet` است. عدم تکرار context در مسیر MockMvc به معنی یکسان‌بودن آن با URL روی پورت واقعی نیست.

| درخواست | نتیجهٔ مشاهده‌شده | علت / محدودیت استنتاج |
|---|---|---|
| `POST /wallet/balance?customerId=1` | 404 | prefix ناقص؛ controller داخل context است |
| `POST /wallet/wallet/create` با CHECKING و فیلدهای کامل | 500 | `TransientPropertyValueException`: `Account.owner` به Customer ذخیره‌نشده اشاره می‌کند |
| `POST /wallet/wallet/credit` با UUID ناموجود | 500 | `NullPointerException` روی `account.getTransactions()`؛ این آزمایش مسیر حساب موجود را اثبات نمی‌کند |
| `POST /wallet/wallet/debit` با accountNumber عددی | 500 | `ConverterNotFoundException` پیش از رسیدن به service |
| `POST /wallet/wallet/balance?customerId=1` | `200 []` | دیتابیس خالی است؛ درستی محاسبهٔ موجودی از این پاسخ نتیجه نمی‌شود |
| `POST /wallet/wallet/transactions?customerId=1` | `200 []` | با stub فعلی سازگار؛ اثبات خواندن ledger نیست |
| `POST /wallet/wallet/balance` بدون پارامتر | 400 | Spring پارامتر الزامی را رد می‌کند |
| `POST /wallet/wallet/balance?customerId=abc` | 500 | `NumberFormatException` مدیریت نشده است |
| ۷ درخواست متوالی balance با یک شناسهٔ تازه | ۶ پاسخ ۲۰۰ و سپس ۴۲۹ | off-by-one به‌صورت واقعی تأیید شد |
| `GET /wallet/v3/api-docs` | 200 | پنج مسیر business در OpenAPI وجود دارند |
| `GET /wallet/swagger-ui/index.html` | 200 | UI مستندات بدون credential در دسترس است |
| `GET /wallet/h2-console` | 404 | در این پیکربندی console فعال نیست؛ وجود H2 به معنی console عمومی نیست |

بدنهٔ create استفاده‌شده:

```json
{
  "nationalCode": "0012345678",
  "firstName": "Review",
  "lastName": "Test",
  "mobile": "09120000000",
  "type": "CHECKING"
}
```

بدنهٔ credit از `requestId=review-credit-1`، شمارهٔ حساب آزمایشی `00000000-0000-0000-0000-000000000001` و amount برابر ۱۰۰۰ استفاده کرد. بدنهٔ debit از `requestId=review-debit-1`، `accountNumber=1` و amount برابر ۱۰۰ استفاده کرد. اعداد و شناسه‌ها fixture آزمایشی‌اند و وجود حسابی با این مقادیر فرض نشده است.

## بررسی محدودیت‌ها

Kafka و Redis در جریان HTTP فعلی استفاده نمی‌شوند؛ بالا آمدن برنامه سلامت آن‌ها را اثبات نمی‌کند. Docker Compose اجرا نشد، imageها pull نشدند و تست network/replication/DLT انجام نشد. فهرست CVE از روی نسخه‌ها حدس زده نشده است. ابزار Postman/curl برای ارسال درخواست فراهم شده، اما اجرای GUI Postman بخشی از این بررسی نیست.

مقایسهٔ entityها و serialization در گزارش دامنه جداگانه ذکر شده‌اند. آزمایش‌های مستقیم شیء Java را نباید معادل integration test پایگاه داده یا HTTP حساب موجود دانست.
