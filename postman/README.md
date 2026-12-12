# تست APIهای BlueKeef

این مجموعه از سورس همین مخزن استخراج شده است. پنج API تجاری در `WalletController` وجود دارد؛ هر پنج مورد `POST` هستند. فایل‌های این پوشه کد برنامه را تغییر نمی‌دهند و تضمین نمی‌کنند مسیرهای دارای باگ پاسخ موفق بدهند. درخواست‌های تغییر موجودی را فقط روی دادهٔ آزمایشی اجرا کنید.

## فایل‌ها و شروع کار

- `BlueKeef.postman_collection.json`: مجموعهٔ Postman با قالب v2.1، پنج درخواست تجاری و دو درخواست مستندات.
- `BlueKeef.local.postman_environment.json`: متغیرهای محیط محلی؛ شناسه‌های واقعی عمداً خالی‌اند.
- `curl.sh`: اجرای جداگانهٔ هر API با curl، بدون نیاز به Postman.

با JDK 21 و Maven Wrapper برنامه را از ریشهٔ مخزن اجرا کنید:

```bash
./mvnw spring-boot:run
```

فایل collection و environment را در Postman با Import وارد و محیط `BlueKeef - local` را انتخاب کنید. متغیر `baseUrl` برابر `http://localhost:8080/wallet` است و **context path** برنامه را هم شامل می‌شود. در نتیجه نشانی کامل ساخت حساب `http://localhost:8080/wallet/wallet/create` است: یک `/wallet` از تنظیم servlet و یکی از annotation کنترلر می‌آید. اگر context یا port را تغییر دادید، فقط `baseUrl` را اصلاح کنید و انتهای آن `/` نگذارید.

احراز هویت HTTP در این سورس پیاده نشده و این مجموعه token ساختگی ندارد. H2 حافظه‌ای است و `ddl-auto=create-drop` دارد؛ بعد از راه‌اندازی مجدد، داده و شناسهٔ قبلی را معتبر فرض نکنید. listener کافکا برای به‌روزرسانی KYC فعال است؛ Redis در مسیر فعلی کیف پول استفاده نمی‌شود.

## قرارداد هر درخواست

نشانی‌های جدول نسبت به `baseUrl` هستند.

| درخواست | روش و مسیر | ورودی | پاسخ موفقی که کد قصد بازگرداندن آن را دارد | محدودیت فعلی |
|---|---|---|---|---|
| ساخت حساب | `POST /wallet/create` | JSON: `nationalCode`, `firstName`, `lastName`, `mobile`, `type` | متن UUID حساب با HTTP 200 | مشتری و حساب در یک تراکنش ذخیره می‌شوند؛ هر بار مشتری جدید ساخته می‌شود و شناسهٔ مشتری در پاسخ نیست. |
| واریز | `POST /wallet/credit` | JSON: `requestId` یکتا، `accountNumber` از نوع String/UUID و `amount` از نوع عدد | آبجکت `accountNumber`, `amount` با HTTP 200 | حساب باید وجود داشته باشد؛ برای retry همان requestId و همان مبلغ را ارسال کنید. |
| برداشت | `POST /wallet/debit` | JSON: `requestId` از نوع String، `accountNumber` از نوع عدد Long، `amount` از نوع عدد | آبجکت `account`, `amount` با HTTP 200 | نام `accountNumber` در این مسیر شناسهٔ عددی دیتابیس است؛ برداشت بیش از موجودی 409 دارد. |
| موجودی حساب‌های مشتری | `POST /wallet/balance?customerId=...` | پارامتر query عددی؛ بدنه ندارد | آرایهٔ `{ "number": <account DB id>, "amount": <number> }` | `number` در این پاسخ UUID نیست. محدودسازی شمارنده ایراد دارد؛ موجودی واریز منهای برداشت است. |
| فهرست تراکنش‌ها | `POST /wallet/transactions?customerId=...` | پارامتر query عددی؛ بدنه ندارد | آرایهٔ `{ "account": <number>, "amount": <number> }` | فیلترهای اختیاری direction، fromAmount و toAmount دارد؛ هنوز pagination ندارد. |

نوع حساب در کد دقیقاً `CHECKING` یا **`SAVING`** است. مقدار `SAVINGS` نوشته‌شده در readme اصلی با enum سازگار نیست. ورودی‌ها `@Valid` ندارند؛ خطاهای تجاری نیز handler مشخصی ندارند، بنابراین نباید انتظار پاسخ‌های تمیز 400/404 از همهٔ ورودی‌های نامعتبر داشت.

تست‌های Postman مسیر موفق، HTTP 200 و شکل پاسخ را بررسی می‌کنند. برای پنهان نکردن نقص‌ها، 500 به‌عنوان پاسخ موفق پذیرفته نشده است. در صورت 200، اعتبارسنجی شکل پاسخ انجام می‌شود؛ اگر سرور قابل دسترسی نباشد یا بدنه خطا باشد، تست موفق ساختگی تولید نمی‌شود.

## نتیجهٔ اجرای HTTP پیش از اصلاح ساخت حساب

در بررسی پیش از اصلاح create در ۲۰۲۶-۱۲-۱۲، برنامه با تنظیمات مخزن و H2 مستقل، فقط با تغییر نشانی bind و port به `127.0.0.1:18080` اجرا شد. Tomcat مقدار context دارای slash انتهایی را normalize کرد و به تغییر `application.yml` نیاز نبود. نتیجه‌های زیر از HTTP واقعی هستند؛ اجرای Postman desktop ادعا نمی‌شود.

| سناریو | نتیجهٔ مشاهده‌شده |
|---|---|
| create با فیلدهای نمونه و `CHECKING` | HTTP 500؛ `TransientPropertyValueException` برای `Account.owner`؛ سپس با ذخیرهٔ مشتری در تراکنش اصلاح شد |
| credit با UUID حساب ناموجود | HTTP 500؛ `NullPointerException`؛ این آزمایش مسیر واریز به حساب موجود را پوشش نمی‌دهد. |
| debit با شناسهٔ عددی | HTTP 500؛ `ConverterNotFoundException` |
| balance با شناسهٔ عددی بدون حساب | HTTP 200 و `[]` |
| transactions با شناسهٔ عددی | HTTP 200 و `[]`؛ منطق سرویس هنوز TODO است. |
| balance بدون `customerId` | HTTP 400 |
| balance با `customerId=abc` | HTTP 500 |
| balance هفت بار پشت‌سرهم برای یک شناسهٔ تازه | شش پاسخ 200 و پاسخ هفتم 429 |
| `/wallet/v3/api-docs` و `/wallet/swagger-ui/index.html` | هر دو HTTP 200 |
| مسیر اشتباه `/wallet/balance` | HTTP 404؛ مسیر واقعی دو بار `wallet` دارد. |
| `/wallet/h2-console` | HTTP 404؛ کنسول H2 در تنظیمات فعال نشده است. |

## شناسه‌ها و ترتیب اجرای واقعی

۱. درخواست `01 - Create account` اطلاعات نمونهٔ ساختگی می‌فرستد. قبل از اجرا `accountNumber` قبلی را خالی می‌کند. فقط وقتی پاسخ 200 و یک UUID معتبر باشد، UUID پاسخ در متغیر `accountNumber` محیط ذخیره می‌شود. پاسخ مورد انتظار متن ساده است؛ parser متن JSON-string را نیز تحمل می‌کند.

۲. `create` هیچ `customerId` یا شناسهٔ عددی حساب برنمی‌گرداند. API ساخت/فهرست مشتری یا endpoint برای به‌دست‌آوردن این شناسه نیز وجود ندارد. بنابراین اجرای کامل جریان فقط با همین پنج API در نسخهٔ فعلی ممکن نیست. برای دادهٔ آماده‌شده در محیط توسعه، `customerId` واقعی را از fixture معتبر یا دیتابیس همان اجرای برنامه بگیرید؛ فرض `customerId=1` قابل اعتماد نیست. این مجموعه دادهٔ پنهانی در دیتابیس وارد نمی‌کند.

۳. با `customerId` واقعی، درخواست `02 - Account balances` را بفرستید. در پاسخ، `number` شناسهٔ عددی داخلی هر حساب است. شناسهٔ حساب انتخابی را دستی در `accountId` قرار دهید. وجود چند حساب به معنی انتخاب خودکار اولین حساب نیست. UUID در `accountNumber` و شناسهٔ عددی در `accountId` باید به حساب موردنظر شما مربوط باشند؛ پاسخ موجودی به‌تنهایی نگاشت UUID به شناسه را ارائه نمی‌کند.

۴. `03 - Credit account` از `accountNumber` استفاده می‌کند. `04 - Debit account` از `accountId` استفاده می‌کند و هر دو درخواست برای هر اجرا `requestId` تازه می‌سازند. برای تکرار دقیق واریز یا برداشت، مقدار `{{$guid}}` را دستی با یک شناسهٔ ثابت جایگزین کنید.

۵. `05 - List transactions` را اجرا کنید. لیست تراکنش‌های مشتری را به ترتیب شناسه برمی‌گرداند.

قبل از واریز، برداشت و queryها، اسکریپت pre-request وجود و شکل شناسهٔ مربوط را بررسی می‌کند. بنابراین `Run collection` روی محیط خالی عمداً جریان موفق انتهابه‌انتها ایجاد نمی‌کند. با رفع باگ‌های برنامه، assertionهای موجود برای بررسی مجدد قابل استفاده‌اند.

محدودسازی فعلی موجودی از درخواست **هفتم** به بعد HTTP 429 می‌دهد، نه ششم. این محدودیت به ازای رشتهٔ `customerId` و در حافظهٔ همان process است، reset روزانه ندارد و درخواست ناموفق نیز می‌تواند شمارنده را زیاد کند. برای آزمون دقیق این مرز باید process تازه یا شناسهٔ آزمایشی استفاده‌نشده داشته باشید؛ برای فرار از محدودیت روی دادهٔ واقعی شناسه‌های تصادفی نسازید.

## curl برای تک‌تک APIها

اسکریپت، header و body پاسخ را نشان می‌دهد و برای پاسخ HTTP ناموفق با کد خروج غیرصفر تمام می‌شود. به bash، Python 3 و curl دارای `--fail-with-body` نیاز دارد. مقادیر شخصی نمونه هستند؛ `ACCOUNT_ID` و `CUSTOMER_ID` واقعی را از محیط تست جایگزین کنید. متغیرهای نمونهٔ خالی زیر عمداً شناسهٔ ساختگی ارسال نمی‌کنند.

```bash
# پایه شامل context path است؛ بنابراین مسیر درخواست /wallet/wallet/... می‌شود.
export BASE_URL='http://localhost:8080/wallet'

# 1) ساخت حساب CHECKING؛ نوع دیگر SAVING است.
ACCOUNT_TYPE=CHECKING bash postman/curl.sh create

# فقط UUID واقعاً برگشتیِ پاسخ موفق create را وارد کنید.
export ACCOUNT_NUMBER=''
# 2) واریز
AMOUNT=100 bash postman/curl.sh credit

# شناسهٔ داخلی واقعی دیتابیس، نه UUID حساب.
export ACCOUNT_ID=''
# 3) برداشت؛ در صورت عدم تعیین REQUEST_ID یک UUID تازه تولید می‌شود.
AMOUNT=25 bash postman/curl.sh debit

export CUSTOMER_ID=''
# 4) موجودی حساب‌های مشتری
bash postman/curl.sh balance
# 5) تراکنش‌های مشتری
bash postman/curl.sh transactions

# مستندات تولیدشده توسط springdoc
bash postman/curl.sh openapi
bash postman/curl.sh swagger
```

معادل curl مستقیم برای مشاهدهٔ دقیق قرارداد:

```bash
curl --include --request POST 'http://localhost:8080/wallet/wallet/create' \
  --header 'Content-Type: application/json' \
  --data '{"nationalCode":"0012345678","firstName":"Test","lastName":"Wallet","mobile":"09120000000","type":"CHECKING"}'

# قبل از اجرا مقدار UUID واقعی را جایگزین کنید.
curl --include --request POST 'http://localhost:8080/wallet/wallet/credit' \
  --header 'Content-Type: application/json' \
  --data '{"requestId":"demo-credit-001","accountNumber":"<ACTUAL_ACCOUNT_UUID>","amount":100}'

# قبل از اجرا ACCOUNT_ID واقعی را جایگزین کنید؛ مقدار accountNumber عدد است.
curl --include --request POST 'http://localhost:8080/wallet/wallet/debit' \
  --header 'Content-Type: application/json' \
  --data '{"requestId":"demo-withdrawal-001","accountNumber":<ACTUAL_ACCOUNT_ID>,"amount":25}'

# قبل از اجرا CUSTOMER_ID واقعی را جایگزین کنید.
curl --include --request POST 'http://localhost:8080/wallet/wallet/balance?customerId=<ACTUAL_CUSTOMER_ID>'
curl --include --request POST 'http://localhost:8080/wallet/wallet/transactions?customerId=<ACTUAL_CUSTOMER_ID>'
```

دستورهای دارای `<ACTUAL_...>` قالب آموزشی‌اند؛ پس از جایگزینی مقدار واقعی قابل اجرا هستند. برای جلوگیری از ارسال placeholder، از `curl.sh` استفاده کنید.

## KYC و کافکا

listener وضعیت KYC را از Kafka دریافت می‌کند. سرویس مالی هنوز شرط KYC را enforce نمی‌کند. قرارداد پیام، نحوهٔ اجرای محلی، retry و DLT در [راهنمای Kafka و KYC](../docs/kafka-kyc-fa.md) آمده است.

## چه چیزی با این مجموعه اثبات نمی‌شود؟

HTTP 200 به‌تنهایی ماندگاری مالی، کسر صحیح برداشت، عدم موجودی منفی، کنترل مالکیت، KYC یا idempotency را اثبات نمی‌کند. برای تست مالی معتبر باید دادهٔ واقعی کنترل‌شده بسازید، موجودی و سطرهای transaction را قبل و بعد بررسی کنید و سناریوهای هم‌زمانی و تکرار درخواست را جداگانه اجرا کنید. در نسخهٔ فعلی چند نقص مستقل مانع این جریان است؛ مجموعه عمداً آن‌ها را با پذیرش 500 یا ساخت شناسهٔ حدسی دور نمی‌زند.

## قرارداد مبلغ و تکرار درخواست

`requestId` برای واریز و برداشت الزامی، حداکثر ۱۲۸ کاراکتر و در همه تراکنش‌ها یکتا است. برای retry، همان مقدار، حساب، نوع عملیات و مبلغ را دوباره بفرستید؛ همان پاسخ ۲۰۰ برمی‌گردد و تراکنش تکراری ثبت نمی‌شود. استفاده متفاوت از شناسه پاسخ ۴۰۹ دارد. مبلغ باید مثبت و محدود به دو رقم اعشار و حداکثر 999999999999.99 باشد. برداشت بیش از موجودی ۴۰۹ است. فقط عملیات موفق ثبت می‌شود؛ شناسهٔ درخواست ردشده رزرو نمی‌شود. پس از restart دیتابیس حافظه‌ای پاک و کلیدهای قبلی فراموش می‌شوند.
