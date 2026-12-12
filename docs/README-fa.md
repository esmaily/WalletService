# راهنمای بررسی عمیق BlueKeef

> این سند و گزارش‌های دامنه/تنظیمات، snapshot بررسی اولیه هستند و ممکن است اصلاحات بعدی را منعکس نکنند. برای وضعیت جدید Kafka به [راهنمای Kafka و KYC](kafka-kyc-fa.md) مراجعه کنید.

این بررسی ابتدا روی commit `977f1bb` در **۱۲ دسامبر ۲۰۲۶** انجام شد. پس از گزارش خطای ساخت حساب، مسیر create اصلاح و تست integration به آن اضافه شد. گزارش‌های آزمایش قبلی به‌وضوح به نسخهٔ پیش از اصلاح اشاره می‌کنند.

پروژه یک نمونهٔ آموزشی/مصاحبه‌ای کیف پول است؛ در `pom.xml` نیز همین توصیف آمده است. در وضعیت فعلی برای نگهداری پول واقعی آماده نیست: برداشت از HTTP خطای قطعی دارد، ثبت و محاسبهٔ تراکنش کامل نیست و هیچ احراز هویت یا کنترل مالکیتی در برنامه دیده نمی‌شود.

## مسیر مطالعه

| سند | محتوای آن |
|---|---|
| [تنظیمات، خط به خط](config-review-fa.md) | تمام تنظیمات YAML، Maven، Docker Compose، Kafka، Hibernate، Redis، cache و مقادیر پیش‌فرض مهم؛ اثر واقعی، خطر و پیشنهاد هر مورد |
| [دامنه، ساختار و منطق برنامه](domain-review-fa.md) | کلاس‌ها و ارتباطشان، اشکالات مالی و JPA، تراکنش، هم‌زمانی، KYC، notification و کیفیت تست‌ها |
| [نتایج اجرای واقعی](runtime-verification-fa.md) | نتایج Maven و HTTP، محدودیت اعتبار هر آزمایش و تفاوت خطای قطعی با ریسک استنباطی |
| [راهنمای Postman و curl](../postman/README.md) | فایل‌های قابل import، بدنهٔ درخواست‌ها، متغیرها، پیش‌نیازها و موانع فعلی APIها |

هر جا گزارش از «مشاهدهٔ اجرا» صحبت می‌کند، آزمایش انجام شده است. عبارت‌های «ریسک»، «پس از فعال‌سازی» و «پیشنهاد» را نباید با رفتار فعلیِ اثبات‌شده یکی دانست. بررسی امنیتی وابستگی‌ها با اسکن CVE، تست بار و تست Kafka واقعی انجام نشده است.

## نقشهٔ معماری

```mermaid
flowchart TD
  HTTP[HTTP client / Postman] --> CTRL[WalletController]
  CTRL --> CONV[Spring ConversionService]
  CONV --> CMD[Create / Credit / Debit command]
  CMD --> SVC[WalletService]
  CTRL --> QUERY[Balance / Transaction query]
  QUERY --> SVC
  SVC --> REPO[AccountRepository / Spring Data JPA]
  REPO --> H2[(H2 in-memory)]
  SVC --> NOTIFY[NotificationService / CompletableFuture]
  NOTIFY --> MSGREPO[MessageRepository]
  MSGREPO --> H2
  KAFKA[Kafka: listener disabled] -.-> LISTENER[CustomerVerificationListener]
  LISTENER -.-> KYC[CustomerVerificationService]
  KYC -.-> CUSTOMER[CustomerRepository]
  CUSTOMER --> H2
  REDIS[Redis configured, unused]
```

این ساختار یک برنامهٔ واحد لایه‌ای است. `infrastructure` ورودی HTTP، ورودی Kafka و پیکربندی را نگه می‌دارد؛ `application` شامل service، entity، repository، command، query و DTO است. جداسازی command/query در نام کلاس‌ها وجود دارد، اما دیتابیس و مدل خواندن/نوشتن جدا نیست و پیاده‌سازی کامل CQRS یا معماری مستقل از JPA نیست. entity و repository به Spring/JPA وابسته‌اند.

شروع برنامه از `WebApplication` است. `@SpringBootApplication` اسکن کامپوننت‌ها و تنظیم خودکار Boot را فعال می‌کند. Spring MVC درخواست JSON را به request تبدیل می‌کند؛ converterهای پروژه باید آن را به command تبدیل کنند؛ service قواعد کسب‌وکار را اجرا کند؛ repository با Hibernate به H2 دسترسی پیدا می‌کند. در کد فعلی بخش مهمی از این قواعد و تبدیل برداشت ناقص است.

## تفاوت نیازمندی و پیاده‌سازی

| نیازمندی readme | رفتار فعلی | نتیجه |
|---|---|---|
| هر مشتری چند حساب | هر create یک Customer جدید می‌سازد و ذخیره می‌کند؛ lookup/reuse ندارد | مدل چند حساب برای یک مشتری در API درست پیاده نشده |
| حساب حتماً یک مالک | ManyToOne وجود دارد، ولی الزام non-null روی رابطه تعریف نشده | FK به‌تنهایی نبودن مالک را ممنوع نمی‌کند |
| `SAVINGS` فقط واریز | enum واقعی `SAVING` است؛ نوع حساب در debit کنترل نمی‌شود | قرارداد و کد متفاوت‌اند؛ محدودیت برداشت اجرا نشده |
| تراکنش deposit/withdrawal | service از credit/debit و تست از deposit/withdrawal استفاده می‌کند | واژگان دامنه یکسان نیست |
| KYC پیش از تراکنش | listener خاموش؛ injection ناقص؛ credit/debit اصلاً verified را بررسی نمی‌کنند | حتی اصلاح Kafka به‌تنهایی قاعدهٔ KYC را اعمال نمی‌کند |
| ۵ استعلام موجودی در روز | HashMap ایستا بدون زمان/TTL؛ شرط `>` | ۶ درخواست مجاز، هفتم ۴۲۹؛ reset روزانه وجود ندارد |
| فهرست تراکنش‌های مشتری | `Collections.emptyList()` | پاسخ ۲۰۰ و آرایهٔ خالی، حتی اگر تراکنش موجود باشد |

## اولویت اصلاح

در این گزارش «بحرانی برای انتشار» به معنی مانع استفادهٔ مالی است؛ الزاماً به معنی exploit اثبات‌شده روی یک سامانهٔ منتشرشده نیست.

| اولویت | مسئله | اقدام مشخص |
|---|---|---|
| بحرانی برای انتشار | هیچ authentication/authorization یا اتصال مالکیت حساب به principal وجود ندارد | هویت کاربر از credential معتبر گرفته شود؛ برای تمام عملیات و خواندن‌ها مالکیت سمت سرور بررسی شود؛ شناسهٔ ارسالی کاربر مجوز نیست |
| بحرانی برای انتشار | مبلغ با `Double`، نبود قواعد مبلغ و موجودی کافی، نادیده‌گرفتن جهت تراکنش | واحد پول و precision مشخص؛ `BigDecimal` یا واحد خرد صحیح؛ مبلغ مثبت و محدود؛ حسابداری جهت‌دار و قواعد نوع حساب/KYC |
| فوری | هر create مشتری تازه می‌سازد | مشتری موجود را با سیاست روشن پیدا/ایجاد کنید؛ unique مناسب برای nationalCode و account number |
| فوری | converter برداشت وجود ندارد؛ شناسهٔ حساب ناسازگار است | قرارداد یکسان شناسهٔ عمومی حساب و converter کامل برای همهٔ commandها |
| فوری | Transaction جدید persist صریح یا cascade ندارد | ذخیرهٔ صریح ledger entry با رابطهٔ owning side صحیح؛ تست دیتابیس واقعی پس از commit |
| فوری | requestId در credit گم می‌شود و idempotency کامل نیست | کلید غیرتهی، دامنهٔ یکتایی تعریف‌شده، payload fingerprint و پاسخ ذخیره‌شده برای تکرار همان درخواست |
| فوری | `@Data` روی گراف دوطرفهٔ JPA | equals/hashCode پایدار و محدود؛ خارج‌کردن رابطه‌ها از toString و equality؛ تست دو تراکنش روی یک حساب |
| فوری | KYC خاموش و کد listener ناقص | constructor injection، اصلاح switch، validation، deserialization، خطاپردازی و تست مصرف واقعی |
| بعد از رفع مسیرهای اصلی | شمارندهٔ موجودی محلی، بدون TTL و غیراتمی | تعریف دقیق «روز» و timezone؛ شمارندهٔ مشترک و اتمی با انقضا؛ کلید از هویت معتبر |
| بعد از رفع مسیرهای اصلی | پیام موفقیت قبل از commit و async بدون پیگیری | outbox در همان تراکنش مالی و worker با retry، وضعیت و idempotency |
| پیش از انتشار | H2 حافظه‌ای، `create-drop`، نبود migration، shutdown فوری | دیتابیس پایدار، migration نسخه‌دار، تنظیمات جداگانهٔ dev/test/prod، shutdown کنترل‌شده |
| پیش از انتشار | Kafka تک‌نودی و بدون تنظیم امن/دسترسی صحیح | آدرس‌های قابل‌دسترسی متناسب با محل کلاینت، نسخهٔ ثابت image، replication و امنیت متناسب با محیط |
| تکمیل کیفیت | تست‌ها ضعیف و ناکام؛ observability محدود | آزمون integration و هم‌زمانی معتبر، health/readiness، metrics، correlation و alert |

## مرز تراکنش و هم‌زمانی را چگونه طراحی کنیم؟

وجود `@Transactional` روی credit/debit فقط مرز تراکنش دیتابیس را تعریف می‌کند. این annotation به‌تنهایی مبلغ را معتبر نمی‌کند، درخواست تکراری را تشخیص نمی‌دهد، SMS را با دیتابیس اتمی نمی‌کند و مانع تمام رقابت‌های برداشت نمی‌شود.

مثال طراحیِ موردنیاز پس از اصلاح کد: اگر موجودی ۱۰۰ باشد و دو برداشت هم‌زمان ۸۰ برسد، هر دو نباید روی موجودی قدیمی تصمیم بگیرند. می‌توان ردیف حساب را در مرز تراکنش قفل کرد یا موجودی مادی‌شده را با update شرطی و کنترل نتیجه تغییر داد. اگر optimistic locking انتخاب شود، همهٔ مسیرهای نوشتن باید نسخهٔ همان aggregate را تغییر دهند و retry محدود داشته باشند. صرف افزودن `@Version` به Account، وقتی عملیات فقط insert در جدول Transaction است، تضمین کافی نمی‌دهد. انتخاب باید با مدل ledger و سطح isolation سازگار باشد. [راهنمای Hibernate 6.5](https://docs.hibernate.org/orm/6.5/userguide/html_single/)

برای idempotency نیز صرف `unique=true` روی requestId کافی نیست. مشخص شود کلید برای چه customer/account/operation یکتا است؛ تکرار کلید با همان payload همان نتیجه را برگرداند و با payload متفاوت conflict بدهد. ثبت کلید، نتیجه و تراکنش مالی باید مرز اتمی مشترک داشته باشند. در این پروژه requestId حتی در converter واریز منتقل نمی‌شود.

## نکتهٔ اصلی Kafka

در کد فعلی `@KafkaListener` کامنت است؛ بنابراین `enable-auto-commit: true` فعلاً جریان فعال مصرف پیام ندارد. خطر آن پس از فعال‌کردن consumer مهم می‌شود. offset نشان می‌دهد مصرف‌کننده تا کجا پیش رفته است، نه اینکه تغییرات کسب‌وکار حتماً در دیتابیس commit شده‌اند.

با auto-commit خاموش می‌توان commit offset را به موفقیت listener وابسته کرد؛ اما اگر listener خطا را catch و فقط log کند، framework بازگشت عادی را موفقیت می‌بیند. پس تغییر یک boolean مشکل این پروژه را حل نمی‌کند. همچنین crash بعد از DB commit و قبل از offset commit می‌تواند پیام را دوباره تحویل دهد؛ handler باید idempotent باشد. توضیح زمان‌بندی auto-commit، حالت‌های ACK، `latest`، گروه مصرف و سایر defaults در سند تنظیمات آمده است. [مستندات commit در Spring Kafka](https://docs.spring.io/spring-kafka/reference/kafka/receiving-messages/message-listener-container.html)

## چک‌لیست یادگیری با اجرای سناریو

1. مسیر create را از request تا SQL دنبال کنید: Customer چه زمانی managed می‌شود؟ Account صاحب کدام رابطه است؟ flush چه زمانی خطای مشتری ذخیره‌نشده را می‌دهد؟
2. برای همان حساب دو تراکنش بسازید و نقش `Set` و equals/hashCode را بررسی کنید؛ موفقیت add در حافظه را با ذخیره در دیتابیس اشتباه نگیرید.
3. واریز ۱۰۰ و برداشت ۴۰ را اجرا کنید؛ خروجی باید ۶۰ باشد. سپس مبلغ صفر، منفی، null، بیش از سقف و برداشت بیش از موجودی را بررسی کنید.
4. یک requestId را دوباره بفرستید؛ هم پاسخ و هم تعداد ردیف‌های ledger را مقایسه کنید. پاسخ HTTP تنها شاهد کافی نیست.
5. مشتری تأییدنشده و حساب SAVING را امتحان کنید؛ هر محدودیت باید در service enforce شود، نه فقط در UI.
6. مرزهای crash را جدا کنید: قبل DB commit، بعد DB commit و قبل offset commit، و حین ارسال notification. مشخص کنید هر کدام چه replay یا retry لازم دارند.
7. موجودی را از چند instance و در مرز روز بخوانید؛ نتیجه باید با سیاست مشترک محدودسازی سازگار بماند.
8. تست integration با DB هدف و Kafka واقعی/کانتینری بنویسید؛ mock به‌تنهایی cascade، serialization و commit را اثبات نمی‌کند.

## محدودهٔ خروجی این بررسی

فایل‌های اضافه‌شده برای مستندسازی و تست دستی‌اند. تنها خطای ذخیرهٔ مشتری در create اصلاح شده؛ سایر منطق مالی و تنظیمات production اصلاح نشده و نه سرویس خارجی یا کانتینر جدیدی برای Kafka/Redis راه‌اندازی شده است. آزمایش HTTP روی instance موقت با H2 تازه انجام و سپس برنامه متوقف شد. فایل Postman وضعیت معیوب فعلی را پنهان نمی‌کند؛ شکست assertion در debit با این کد مورد انتظار است و باید بعد از اصلاح برنامه رفع شود.
