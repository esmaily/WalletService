> این گزارش snapshot بررسی اولیه است؛ تنظیمات Kafka پس از آن تغییر کرده‌اند. [وضعیت فعلی Kafka](kafka-kyc-fa.md).

# بررسی ریز تنظیمات و زیرساخت Wallet

تاریخ بررسی: ۲۰۲۶-۱۲-۱۲. این سند وضعیت **کد فعلی مخزن** را توضیح می‌دهد؛ هیچ‌کدام از پیشنهادهای آن به تنظیمات برنامه اعمال نشده‌اند. دامنه، تمام تنظیمات صریح `application.yml`، `AppConfig`، `dc.yml`، `pom.xml` و Maven Wrapper، به‌اضافه پیش‌فرض‌های مهمی است که بر رفتار این پروژه اثر می‌گذارند. فهرست تمام هزاران گزینه قابل‌تنظیم Spring/Kafka هدف این سند نیست.

برچسب‌ها: **صریح** یعنی در فایل پروژه نوشته شده؛ **پیش‌فرض** یعنی از نسخه وابستگی می‌آید؛ **غیرفعال/بی‌اثر** یعنی با وضعیت فعلی کد، آن رفتار عملی نمی‌شود؛ **وابسته به محیط** یعنی بدون مشاهده تنظیمات اجرا یا image نهایی نمی‌توان مقدار مؤثر را قطعی دانست. متغیر محیطی، آرگومان خط فرمان و فایل خارجی می‌توانند مقادیر زیر را override کنند؛ بنابراین این سند، مبنای نسخه داخل مخزن است، نه ادعای مشاهده تنظیمات یک production ناشناخته.

## ۱. نتیجه‌ای که باید از ابتدا بدانیم

- این پیکربندی برای نمونه آموزشی است: دیتابیس حافظه‌ای، `create-drop`، نبود احراز هویت، نبود migration و توقف فوری دارد. اجرای موفق برنامه، نشانه مناسب‌بودن آن برای پول واقعی نیست.
- Kafka در کد فعلی مصرف‌کننده فعال ندارد: `@KafkaListener` کامنت شده است. خطرات consumer که در ادامه آمده، هنگام فعال‌شدن مسیر مطرح می‌شود.
- Redis dependency و container وجود دارند، اما در منطق برنامه هیچ استفاده‌ای از Redis دیده نمی‌شود. cache تعریف‌شده هم حافظه‌ای است و در مسیرهای فعلی استفاده نشده است.
- شش کلید Hibernate اشتباه نوشته شده‌اند. غیرفعال‌بودن فعلی cache سطح دوم، حاصل پیش‌فرض provider است؛ این YAML آن را درست کنترل نمی‌کند.
- نشانی پیش‌فرض Kafka در Boot برابر `localhost:9092` است، ولی Compose پورت `9090` را منتشر و `broker:9090` را advertise می‌کند؛ اتصال میزبان با این ترکیب آماده نیست.

## ۲. تمام تنظیمات `application.yml`

### هویت برنامه، وب و چرخه عمر

| تنظیم صریح | معنا و اثر واقعی در پروژه | خطر یا نکته | پیشنهاد |
|---|---|---|---|
| `spring.application.name: wallet` | نام منطقی سرویس برای بخش‌هایی که نام برنامه را مصرف می‌کنند؛ به‌خودی‌خود URL، احراز هویت یا service discovery نمی‌سازد. | نام یکسان بین محیط‌ها بدون label محیط می‌تواند log/metric را مبهم کند. | نام سرویس ثابت و برچسب جداگانه محیط/نسخه در telemetry. |
| `server.port: 8080` | HTTP embedded Tomcat روی 8080. | تداخل با سرویس دیگر؛ `server.address` محدود نشده و معمولاً فقط loopback نیست. | برای توسعه محلی در صورت نیاز `server.address=127.0.0.1`؛ برای استقرار، شبکه و ingress مشخص. |
| `server.servlet.context-path: /wallet/` | پیشوند servlet context؛ Tomcat slash انتهایی context را normalize می‌کند، بنابراین base قابل‌استفاده `/wallet` است. نگاشت controller بعد از آن قرار می‌گیرد. | `/wallet` بخشی از قرارداد API است؛ اشتباه در reverse proxy یا دوبار افزودن آن، 404 می‌دهد. | مقدار canonical `/wallet`؛ مستندسازی base URL و مسیر health/docs پشت proxy. |
| `server.shutdown: immediate` | فرصت graceful برای پایان درخواست‌های HTTP فعال فراهم نمی‌کند. این گزینه معادل `kill -9` نیست؛ beanها هنوز در بسته‌شدن معمول context چرخه shutdown خود را دارند. | هنگام deploy ممکن است عملیات DB انجام شده باشد ولی پاسخ نرسد؛ retry کاربر بدون idempotency می‌تواند عملیات را تکرار کند. | `graceful` همراه timeout مناسب و مهلت بیشتر در orchestrator؛ idempotency مستقل از shutdown لازم است. |

رفتار graceful در [مستندات نسخه ۳٫۳ Spring Boot](https://docs.spring.io/spring-boot/3.3/reference/web/graceful-shutdown.html) توضیح داده شده است. محدودکردن زمان هر فاز با `spring.lifecycle.timeout-per-shutdown-phase` انجام می‌شود؛ عدد آن باید با زمان واقعی درخواست‌ها و سیاست توقف میزبان هماهنگ شود.

### اتصال دیتابیس و JPA

| تنظیم صریح | معنا و اثر واقعی | خطر یا نکته | پیشنهاد |
|---|---|---|---|
| `spring.datasource.url: jdbc:h2:mem:keefDB` | یک دیتابیس نام‌دار H2 داخل حافظه همین JVM/classloader. اتصال‌های همان JVM با نام یکسان آن را می‌بینند. | با پایان process داده از بین می‌رود؛ هر replica دیتابیس مستقل دارد. H2 رفتار SQL، constraint و locking دیتابیس نهایی را کامل نمایندگی نمی‌کند. | برای توسعه سبک مناسب؛ برای تست integration و production از موتور هدف استفاده شود. |
| `spring.datasource.username: sa` | نام کاربر H2. | کاربر پیش‌فرض با اختیار زیاد، الگویی نامناسب برای انتقال مستقیم به محیط واقعی است. در این URL شبکه‌ای باز نشده است. | کاربر محدود برای برنامه و کاربر جداگانه migration در دیتابیس واقعی. |
| `spring.datasource.password: password` | رمز ثابت موجود در مخزن؛ برای اتصال embedded فعلی مصرف می‌شود. | برای محیط مشترک یا دیتابیس واقعی secret مناسب نیست؛ تعویض URL بدون تعویض credentials خطرناک است. | secret بیرونی و profile مجزا؛ رمز واقعی را در Git قرار ندهید. |
| `spring.datasource.driverClassName: org.h2.Driver` | این نام camelCase با binding معمول Boot معتبر است؛ `driver-class-name` شکل رایج‌تر است. dependency H2 در runtime موجود است. | تغییر URL به PostgreSQL با باقی‌ماندن این driver موجب شکست راه‌اندازی می‌شود. | حذف مقدار زائد و اتکا به تشخیص URL، یا تغییر هماهنگ URL/driver/dependency. |
| `spring.jpa.open-in-view: true` | EntityManager در طول درخواست وب باز می‌ماند؛ امکان lazy-load بعد از پایان transaction سرویس فراهم می‌شود. | query پنهان، N+1، هزینه غیرمنتظره در serialization و خواندن خارج از snapshot تراکنش سرویس. بازبودن EntityManager به معنی یک transaction سراسری برای HTTP نیست. | DTO و query هدفمند داخل service transaction؛ سپس `false`. تغییر تنها این flag ممکن است اشکالات پنهان lazy-loading را آشکار کند. |
| `spring.jpa.show-sql: true` | نمایش SQL تولیدشده Hibernate؛ کلید صحیح و مؤثر است. | حجم log، افشای ساختار DB و هزینه I/O. به‌تنهایی همه bind parameterها را چاپ نمی‌کند؛ فعال‌کردن TRACE پارامترها ریسک داده حساس را بیشتر می‌کند. | در production `false`؛ logger کنترل‌شده، نمونه‌برداری slow query و masking. |
| `spring.jpa.hibernate.ddl-auto: create-drop` | Hibernate schema را هنگام ساخت SessionFactory بازسازی و هنگام بسته‌شدن معمول آن حذف می‌کند. | با DB پایدار می‌تواند جداول و داده موجود را در شروع پاک کند. migration، audit و rollback نسخه‌بندی‌شده ندارد. | فقط محیط disposable؛ برای DB پایدار Flyway/Liquibase و معمولاً `validate` یا `none`. `update` جایگزین migration قابل‌بررسی نیست. |

در URL فعلی `DB_CLOSE_DELAY=-1` وجود ندارد؛ در H2 حافظه‌ای، بستن آخرین اتصال به‌طور پیش‌فرض می‌تواند دیتابیس را از بین ببرد. وجود connection pool معمولاً اتصال‌ها را در طول اجرا زنده نگه می‌دارد، اما این تضمین ماندگاری نیست. افزودن `DB_CLOSE_DELAY=-1` فقط عمر داخل JVM را تغییر می‌دهد و داده را روی دیسک پایدار نمی‌کند. [مرجع H2](https://h2database.com/html/features.html#in_memory_databases)

### شش تنظیم Hibernate که مسیرشان اشتباه است

Spring Boot prefix `spring.jpa.properties.` را حذف می‌کند و ادامه کلید را به provider می‌دهد؛ خودکار `hibernate.` اضافه نمی‌کند. در این map، relaxed binding مانند سایر properties اعمال نمی‌شود. بنابراین نام دقیق ضروری است. [قاعده رسمی Boot](https://docs.spring.io/spring-boot/3.3/how-to/data-access.html#howto.data-access.jpa-properties)

| کلید فعلی زیر `spring.jpa.properties` | وضعیت واقعی | کلید درست زیر همان بخش | معنای گزینه درست و خطر |
|---|---|---|---|
| `format_sql: true` | بی‌اثر به‌عنوان تنظیم Hibernate؛ انتظار format را برآورده نمی‌کند. | `hibernate.format_sql: true` | خواناترکردن SQL؛ تعداد خطوط و حجم خروجی را زیاد می‌کند. |
| `use_sql_comments: true` | بی‌اثر. | `hibernate.use_sql_comments: true` | افزودن comment توصیفی به SQL؛ برای debugging مفید، اما metadata بیشتری به log/DB می‌فرستد. |
| `use_minimum_puts: false` | بی‌اثر. | `hibernate.cache.use_minimal_puts: false` | علاوه بر prefix، **minimum اشتباه و minimal صحیح است**. گزینه درست، trade-off تعداد خواندن و نوشتن cache را کنترل می‌کند؛ consistency مالی را به‌تنهایی حل نمی‌کند. |
| `use_second_level_cache: false` | بی‌اثر؛ با این dependencyها و نبود provider، L2 به‌طور پیش‌فرض خاموش است. | `hibernate.cache.use_second_level_cache: false` | cache مشترک بین Sessionها را خاموش می‌کند؛ first-level cache خود EntityManager را حذف نمی‌کند. |
| `use_query_cache: false` | بی‌اثر؛ query cache پیش‌فرض هم خاموش است. | `hibernate.cache.use_query_cache: false` | caching نتیجه query؛ روشن‌کردن عمومی آن بدون تحلیل invalidation و workload معمولاً مناسب موجودی کیف پول نیست. |
| `cache_region_factory: org.hibernate.cache.internal.NoCachingRegionFactory` | بی‌اثر؛ کلید و ساختار نام نادرست است. | `hibernate.cache.region.factory_class: org.hibernate.cache.internal.NoCachingRegionFactory` | انتخاب provider بدون cache؛ با `false`های بالا عموماً زائد اما صریح است. |

نکته عملی: خاموش‌بودن مؤثر cache در این build نباید باعث شود فکر کنیم تمام این خطوط درست‌اند. اگر بعداً dependency یا provider اضافه شود، کلیدهای غلط همچنان آن رفتار را کنترل نمی‌کنند. نام کلیدها و پیش‌فرض RegionFactory در [راهنمای Hibernate 6.5](https://docs.hibernate.org/orm/6.5/userguide/html_single/#caching) آمده‌اند.

نمونه اصلاح **فقط نام کلیدها**، نه پیشنهاد روشن‌کردن log در production:

```yaml
spring:
  jpa:
    properties:
      hibernate.format_sql: true
      hibernate.use_sql_comments: true
      hibernate.cache.use_minimal_puts: false
      hibernate.cache.use_second_level_cache: false
      hibernate.cache.use_query_cache: false
      hibernate.cache.region.factory_class: org.hibernate.cache.internal.NoCachingRegionFactory
```

### Cache و Redis

| تنظیم صریح | اثر واقعی | خطر یا نکته | پیشنهاد |
|---|---|---|---|
| `spring.cache.type: simple` | provider حافظه‌ای را برای auto-configuration انتخاب می‌کند؛ ولی این پروژه خودش `CacheManager` تعریف کرده و caching annotationها هم فعال نشده‌اند. این خط عامل ساخت bean فعلی نیست. | تصور غلط اینکه Redis به دلیل dependency، cache برنامه شده است. | یک تصمیم روشن درباره عدم cache، Caffeine یا Redis؛ جلوگیری از چند تنظیم متناقض. |
| `spring.data.redis.host: localhost` | مقصد Redis برای auto-configured connection factory؛ در اجرای مستقیم روی میزبان با publish پورت Compose سازگار است. | داخل container، localhost همان container برنامه است؛ Redis container دیگر است. | برای برنامه داخل شبکه Compose، hostname سرویس `redis`؛ برای میزبان localhost. |
| `spring.data.redis.port: 6379` | پورت Redis. | password، ACL و TLS در فایل تعریف نشده؛ تنظیم endpoint به‌تنهایی rate limiter یا cache نمی‌سازد. | تنظیم امنیت و timeout در صورت استفاده واقعی. |

در `AppConfig` تمام اجزای تنظیم‌شده چنین‌اند:

| کد | اثر و ارزیابی |
|---|---|
| `@Configuration` | کلاس در component scan زیر `ir.rahgozin.wallet` قرار دارد و وارد context می‌شود. proxy پیش‌فرض configuration فعال است؛ با یک bean اثر عملی خاصی ندارد. |
| `@Bean public CacheManager internalCache()` | bean با نام `internalCache` و نوع `CacheManager` می‌سازد. نام bean به معنی نام region/cache نیست. تعریف دستی manager مانع انتخاب خودکار provider جایگزین توسط Boot می‌شود. |
| `new ConcurrentMapCacheManager()` | mapهای local در حافظه process؛ cacheها در صورت درخواست می‌توانند به‌صورت پویا ایجاد شوند. TTL، سقف اندازه و eviction زمان‌دار تنظیم نشده؛ هر replica cache جدا دارد. اگر بعداً برای موجودی استفاده شود، stale data، رشد حافظه و invalidation باید طراحی شود. |
| `setAllowNullValues(false)` | ذخیره value برابر `null` مجاز نیست؛ اگر متد cache‌شونده بعداً null برگرداند و آن را cache کند، خطا محتمل است. باید قرارداد عدم null یا شرطی مانند `unless = "#result == null"` مشخص شود. |
| نبود `@EnableCaching`، `@Cacheable`، `@CachePut` و `@CacheEvict` | در جست‌وجوی کد هیچ مصرف annotation-based دیده نشد؛ مصرف مستقیم CacheManager هم دیده نشد. bean ساخته می‌شود اما فعلاً cache کاربردی برای درخواست‌های کیف پول وجود ندارد. |

Spring Cache، Hibernate L2، Redis و persistence context چهار مفهوم متفاوت‌اند؛ روشن‌کردن یکی دیگری را روشن نمی‌کند. Spring Boot شروط فعال‌سازی annotationها و کناررفتن auto-configuration در حضور manager دستی را مستند کرده است. [Spring Boot Caching 3.3](https://docs.spring.io/spring-boot/3.3/reference/io/caching.html)

### Kafka: هر سه مقدار صریح

| تنظیم | اثر پس از فعال‌شدن consumer | خطر مشخص در این پروژه | پیشنهاد |
|---|---|---|---|
| `spring.kafka.consumer.enable-auto-commit: true` | commit offset به خود Kafka client سپرده می‌شود؛ مقدار صریح، پیش‌فرض امن‌تر container Spring را override می‌کند. | offset با موفقیت business operation یکی نیست؛ exception بلعیده‌شده listener به شکل موفقیت ظاهری برمی‌گردد. | `false` و تعریف دقیق زمان موفقیت، error handler، retry/DLT و idempotency. صرف تغییر boolean کافی نیست. |
| `spring.kafka.consumer.auto-offset-reset: latest` | فقط وقتی offset معتبر قبلی برای group/partition موجود نیست، مصرف از انتهای فعلی شروع می‌شود. | گروه جدید، پاک‌شدن offset یا partition جدید ممکن است رویدادهای قبلی KYC را نخواند. restart معمول با offset معتبر، به انتها نمی‌پرد. | سیاست replay صریح؛ برای KYC اغلب پردازش idempotent همراه earliest یا workflow بازسازی لازم است؛ انتخاب به قرارداد retention و منبع حقیقت بستگی دارد. |
| `spring.kafka.consumer.group-id: wallet_consumer_group_id` | اعضای همین group پارتیشن‌ها را بین خود تقسیم و offset مشترک استفاده می‌کنند. | استفاده ناخواسته dev و production روی یک cluster/topic، پیام‌ها را بین محیط‌ها تقسیم می‌کند؛ هر replica همه پیام‌ها را دریافت نمی‌کند. | گروه جدا برای محیط/کارکرد، و ثابت‌ماندن آن در rollout عادی. |

#### Auto commit دقیقاً چه می‌کند؟

offset، شماره موقعیت پیام در partition است؛ commit معمولاً موقعیت **پیام بعدی** را ذخیره می‌کند. بعد از crash، مصرف از committed offset ادامه پیدا می‌کند. commit offset، commit تراکنش دیتابیس نیست.

در Kafka client کلاسیک ۳٫۷٫۱ این پروژه، بررسی زمان auto commit در چرخه consumer/poll انجام می‌شود؛ فاصله پیش‌فرض `auto.commit.interval.ms` برابر ۵۰۰۰ میلی‌ثانیه است. جمله «یک thread مستقل هر ۵ ثانیه، وسط اجرای هر listener، حتماً offset را commit می‌کند» توصیف دقیقی برای این مسیر نیست. heartbeat مستقل را با commit offset اشتباه نگیریم. close و rebalance هم در چرخه مدیریت offset نقش دارند. این نتیجه علاوه بر مستندات با بررسی bytecode محلی `ConsumerCoordinator` همان نسخه تأیید شد.

برای listener همگام که همه recordهای poll را پیش از poll بعدی کامل و موفق پردازش کند، auto commit الزاماً at-most-once نیست؛ همچنان تکرار بعد از crash ممکن است. اگر کار به thread دیگر سپرده شود، فقط داخل buffer جمع شود یا خطا به‌ظاهر موفق برگردد، offset می‌تواند جلوتر از کار واقعاً انجام‌شده قرار گیرد. [قرارداد رسمی KafkaConsumer 3.7](https://kafka.apache.org/37/javadoc/org/apache/kafka/clients/consumer/KafkaConsumer.html)

در کد این پروژه مشکل ملموس‌تر است: `handleKycVerificationEvent` همه `Exception`ها را می‌گیرد و فقط log می‌کند. اگر listener فعال شود، framework نمی‌فهمد پردازش شکست خورده است. این خطا با `enable-auto-commit=false` هم به‌تنهایی حل نمی‌شود؛ `RECORD` و `BATCH` نیز بازگشت عادی را موفقیت می‌بینند. افزون بر آن، dependencyهای `CustomerVerificationListener` و `CustomerVerificationService` تزریق نشده‌اند و `switch` در case `ID`، `break` ندارد.

| سناریو پس از فعال‌سازی | نتیجه محتمل | دفاع لازم |
|---|---|---|
| DB commit موفق، process قبل از offset commit می‌میرد | پیام دوباره می‌رسد. | event ID یکتا و ثبت idempotency در همان transaction DB. |
| کار async هنوز تمام نشده، consumer جلو می‌رود و offset commit می‌شود | بعد از crash کار ممکن است دیگر تکرار نشود. | مدل acknowledgment هماهنگ با completion واقعی، کنترل ترتیب و backpressure. |
| خطا catch و swallow می‌شود | container فرصت retry ندارد و موقعیت جلو می‌رود. | انتشار خطا و error handler با retry محدود و DLT قابل‌پایش. |
| وضعیت KYC جدید پردازش شده، رویداد قدیمی دیرتر می‌رسد | وضعیت جدید با قدیمی overwrite می‌شود. | کلید partition بر اساس customer و کنترل event version/sequence در DB. |

از Spring Kafka ۲٫۳ به بعد container، در نبود مقدار صریح، auto commit را `false` می‌گذارد؛ AckMode پیش‌فرض `BATCH` است. `RECORD` یعنی commit بعد از بازگشت موفق listener هر record؛ `BATCH` بعد از پردازش همه recordهای poll؛ `MANUAL`/`MANUAL_IMMEDIATE` کنترل acknowledgment را به کد می‌دهند. manual به‌خودی‌خود تضمین قوی‌تری نیست؛ ack زودهنگام همان خطر را می‌سازد. [Spring Kafka: committing offsets](https://docs.spring.io/spring-kafka/reference/kafka/receiving-messages/message-listener-container.html#committing-offsets)

برای این سرویس، نقطه شروع قابل‌بررسی `enable-auto-commit=false` و listener همگام با `ack-mode=record` است؛ service باید DB transaction خود را پیش از بازگشت تکمیل کند، خطاها منتشر شوند و duplicateها بی‌اثر باشند. این طرح **exactly-once اتمیک میان Kafka و DB نمی‌سازد**. Kafka transaction هم بدون طراحی جداگانه، commit دیتابیس خارجی را اتمیک نمی‌کند.

#### پیش‌فرض‌ها و تنظیمات مفقود مهم Kafka

این مقادیر صریحاً در YAML نوشته نشده‌اند. پیش‌فرض Boot از bytecode محلی `spring-boot-autoconfigure-3.3.3.jar` و پیش‌فرض client از نسخه ۳٫۷٫۱ بررسی شد؛ فرض اجرای بدون override است.

| گزینه | پیش‌فرض/وضعیت | پیامد |
|---|---|---|
| `spring.kafka.bootstrap-servers` | Boot: `localhost:9092` | با Compose فعلی که 9090 را publish می‌کند ناسازگار است. |
| `key-deserializer` و `value-deserializer` | Boot: `StringDeserializer` برای هر دو | امضای listener، `KycVerificationEvent` می‌خواهد؛ JSON متن به‌خودی‌خود به این DTO تبدیل نمی‌شود. converter یا JsonDeserializer با schema/type مشخص لازم است. |
| `auto.commit.interval.ms` | client: `5000` | پایین‌آوردن interval مشکل business failure را حل نمی‌کند و commit traffic را بیشتر می‌کند. |
| `max.poll.records` | client: `500` | بودجه زمان پردازش باید برای کل رکوردهای یک poll کافی باشد؛ محدودکردن آن، سقف همه fetch memory نیست. |
| `max.poll.interval.ms` | client: `300000` | پردازش طولانی بین pollها می‌تواند rebalance و duplicate ایجاد کند؛ افزایش کورکورانه، تشخیص گیرکردن را کند می‌کند. |
| `session.timeout.ms` / `heartbeat.interval.ms` | client classic: `45000` / `3000` | سلامت عضویت group با heartbeat سنجیده می‌شود؛ با زمان مجاز پردازش poll متفاوت است. |
| `isolation.level` | Boot/client: `read_uncommitted` | اگر producer transaction داشته باشد، داده transaction abortشده نیز می‌تواند دیده شود؛ برای مصرف transactional مناسب، `read_committed` بررسی شود. این گزینه درباره JDBC isolation نیست. |
| `security.protocol` | client: `PLAINTEXT` | احراز هویت و encryption پیکربندی نشده‌اند. |
| retry/DLT سفارشی | در پروژه وجود ندارد. | فرض‌کردن retry بی‌نهایت یا تحویل دائمی اشتباه است؛ handler پیش‌فرض هم جای سیاست تجاری قابل‌پایش را نمی‌گیرد. |
| concurrency سفارشی | تعریف نشده؛ container پیش‌فرض یک consumer دارد. | افزایش concurrency بیش از تعداد partition بهره‌ای ندارد؛ ترتیب بین partitionها تضمین سراسری ندارد. |
| topic bean و producer عملیاتی | `NewTopic` و `KafkaTemplate` مصرف‌شده در کد دیده نشد. | YAML consumer به معنی ایجاد قرارداد topic یا ارسال notification در Kafka نیست. |

مرجع مقادیر client: [Consumer configuration Kafka 3.7](https://kafka.apache.org/37/generated/consumer_config.html). برای رفتار خاص Boot، constructorهای `KafkaProperties` و `KafkaProperties.Consumer` همان jar محلی بررسی شدند؛ پیش‌فرض خام Kafka با پیش‌فرض Spring Boot یکسان فرض نشده است.

## ۳. تمام اجزای `dc.yml`

این فایل **برنامه Java را containerize نمی‌کند**؛ فقط ZooKeeper، Kafka و Redis را تعریف کرده است. نه Dockerfile برنامه در مخزن وجود دارد و نه service مربوط به app. چون نام فایل `dc.yml` است، اجرای قابل‌تکرار باید نام آن را بدهد: `docker compose -f dc.yml ...`.

| تنظیم | کارکرد | خطر/پیشنهاد |
|---|---|---|
| `version: '3.8'` | مشخصه فرمت قدیمی Compose. | در Compose جدید informational/obsolete است و نسخه موتور را pin نمی‌کند. [مرجع Docker](https://docs.docker.com/reference/compose-file/version-and-name/) |
| service `zookeeper` | نام DNS داخل شبکه پیش‌فرض Compose. | یک node، بدون quorum مقاوم؛ فقط محیط آزمایشی. |
| `zookeeper.image: confluentinc/cp-zookeeper:latest` | دریافت tag متغیر. | build تکرارپذیر نیست؛ نسخه آن با Kafka تضمین نشده. pin نسخه سازگار یا digest لازم است. |
| `container_name: zookeeper` | نام container ثابت. | تداخل دو checkout/stack و دشواری scale. نام service برای DNS کافی است. |
| `ZOOKEEPER_SERVER_ID: 1` | شناسه node. | در ensemble واقعی باید یکتا باشد؛ `1`، quorum یا redundancy نمی‌سازد. |
| `ZOOKEEPER_CLIENT_PORT: 2181` | پورت داخلی client ZooKeeper. | ZooKeeper عموماً فقط باید برای اجزای داخلی در دسترس باشد. |
| `ZOOKEEPER_TICK_TIME: 2000` | واحد زمان پایه ZooKeeper بر حسب ms برای timerهای هماهنگی. | تغییر بدون هماهنگی timeoutهای session و شبکه می‌تواند قطع‌و‌وصل کاذب یا تشخیص کند بسازد. |
| `"22181:2181"` | port میزبان 22181 به پورت داخلی 2181. | host IP محدود نشده؛ طبق تنظیم شبکه Docker روی interfaceهای میزبان منتشر می‌شود. برای local، `127.0.0.1:22181:2181` یا حذف publish در صورت عدم نیاز. |
| service `broker` | نام داخلی Kafka. | یک broker، تحمل خرابی broker ندارد. |
| `broker.image: confluentinc/cp-kafka:latest` | tag متغیر Kafka/Confluent. | ZooKeeper از Confluent Platform ۸٫۰ حذف شده؛ اگر latest به ۸ یا بعد برسد، این پیکربندی ZooKeeper-mode کافی نیست. نسخه واقعاً pullشده باید inspect شود. |
| `container_name: broker` | نام container ثابت. | تداخل stack و مانع scale معمول Compose؛ حذف معمولاً ساده‌تر است. |
| `"9090:9090"` | TCP پورت میزبان به همان پورت container. | publish شدن پورت، bootstrap برنامه یا advertised endpoint را اصلاح نمی‌کند. |
| `depends_on: zookeeper` | ترتیب شروع service. | فقط شروع container، نه آماده‌بودن واقعی ZooKeeper. healthcheck و شرط `service_healthy` برای readiness لازم است. |
| `KAFKA_BROKER_ID: 1` | شناسه broker در ZooKeeper mode. | هر broker شناسه یکتا لازم دارد؛ برای KRaft تنظیمات متفاوت است. |
| `KAFKA_AUTO_CREATE_TOPICS_ENABLE: "true"` | اجازه ساخت خودکار topic در صورت درخواست سازگار client. | typo در نام topic می‌تواند topic اشتباه با partition/retention/default نامناسب بسازد. در محیط کنترل‌شده، provisioning صریح بهتر است. |
| `KAFKA_ZOOKEEPER_CONNECT: zookeeper:2181` | broker از DNS داخلی Compose و پورت داخل container استفاده می‌کند. | این مقدار درست از 22181 میزبان استفاده نمی‌کند؛ ولی فقط برای image پشتیبان ZooKeeper قابل‌استفاده است. |
| `KAFKA_LISTENER_SECURITY_PROTOCOL_MAP: PLAINTEXT:PLAINTEXT` | نگاشت نام listener به protocol بدون TLS/SASL. | ترافیک رمزنگاری و هویت client پیکربندی نشده؛ برای production نیاز به TLS/SASL/ACL و محدودسازی شبکه دارد. |
| `KAFKA_ADVERTISED_LISTENERS: PLAINTEXT://broker:9090` | endpointی که broker به client معرفی می‌کند. | `broker` عموماً در DNS میزبان قابل resolve نیست؛ bootstrap روی localhost کافی نیست، اتصال بعدی به این address می‌رود. |
| `KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR: 1` | replication برای topic داخلی offsetهای consumer. | برای تک broker لازم/مناسب demo، اما از دست رفتن داده آن می‌تواند موقعیت مصرف را از بین ببرد. |
| `KAFKA_TRANSACTION_STATE_LOG_MIN_ISR: 1` | حداقل replica در sync برای log داخلی transaction. | تحمل از دست رفتن تنها node ندارد؛ این مقدار، `min.insync.replicas` تمام topicهای business نیست. |
| `KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR: 1` | replication برای state transactionهای Kafka. | در این برنامه producer transaction نداریم؛ این setting به‌تنهایی transactional messaging فعال نمی‌کند و durability تک node باقی است. |
| service `redis` و `image: redis:latest` | Redis مستقل با image متغیر. | قرارداد نسخه pin نشده و app فعلاً از آن استفاده نمی‌کند. |
| `"6379:6379"` | Redis روی پورت میزبان منتشر می‌شود. | ACL/password/TLS در Compose تعریف نشده؛ امنیت نهایی image و شبکه باید بررسی شود. روی local بهتر است publish به loopback محدود شود. |

حذف ZooKeeper در نسخه‌های جدید، یک **ریسک واقعی ناشی از tag متغیر** است؛ از روی فایل نمی‌توان گفت کدام digest امروز روی ماشین اجرا شده است. [Confluent: حذف ZooKeeper در ۸٫۰ به بعد](https://docs.confluent.io/platform/8.2/installation/docker/config-reference.html#required-kafka-configurations-for-kraft-mode). تفاوت start و readiness نیز در [مستندات Compose](https://docs.docker.com/compose/how-tos/startup-order/) آمده است.

### مسئله listeners را با bootstrap اشتباه نگیریم

سه نشانی جدا داریم:

1. `listeners`: broker کجا socket باز کند؛ در فایل صریحاً تعیین نشده و رفتار startup script image باید بررسی شود. در برخی imageهای Confluent مقدار آن از advertised listeners مشتق می‌شود؛ نبود این خط را به‌تنهایی شکست قطعی راه‌اندازی نمی‌دانیم.
2. `advertised.listeners`: broker چه نشانی‌ای به client برگرداند. این نشانی باید از محل اجرای همان client قابل دسترسی باشد.
3. `bootstrap.servers`: client از کجا discovery را شروع کند؛ اتصال اولیه تمام مسیر نیست.

برای **توسعه محلی** با app روی میزبان و ابزارهای داخل Docker، شکل قابل‌فهم این است؛ این snippet طرح listener است و جایگزین کامل فایل نیست، زیرا ابتدا باید image و ZooKeeper/KRaft انتخاب و pin شوند:

```yaml
# broker environment
KAFKA_LISTENERS: INTERNAL://0.0.0.0:29092,EXTERNAL://0.0.0.0:9090
KAFKA_ADVERTISED_LISTENERS: INTERNAL://broker:29092,EXTERNAL://localhost:9090
KAFKA_LISTENER_SECURITY_PROTOCOL_MAP: INTERNAL:PLAINTEXT,EXTERNAL:PLAINTEXT
KAFKA_INTER_BROKER_LISTENER_NAME: INTERNAL
# host app: spring.kafka.bootstrap-servers=localhost:9090
# app inside Compose: spring.kafka.bootstrap-servers=broker:29092
```

این نمونه PLAINTEXT صرفاً محلی است. برای client روی ماشین دیگر، `localhost` در advertised بیرونی غلط است و باید DNS قابل‌دسترسی مقصد جایگزین شود. [مثال رسمی Confluent از listener داخلی/میزبان](https://docs.confluent.io/platform/7.7/installation/docker/config-reference.html)

### چیزهایی که در Compose وجود ندارند

- `volumes` پایدارِ نام‌دار یا bind mount تعریف نشده‌اند. ممکن است image volume ناشناس بسازد، ولی فایل قرارداد بازیابی قابل‌اتکا ندارد؛ recreate/down و تغییر image را حفظ دائمی داده فرض نکنید.
- healthcheck، restart policy، resource limit، TLS/secret/ACL و backup تعریف نشده‌اند. برای محیط محلی کوچک قابل‌قبول است، اما برای availability و امنیت عملیاتی برنامه‌ای وجود ندارد.
- تعداد replica برای broker/ZooKeeper یک است؛ replication factor ۱ نباید با HA اشتباه شود.
- producer `acks`، topic retention، partition count، replication business topic و business `min.insync.replicas` در این فایل تعریف نشده‌اند. تنظیمات topic داخلی، جای آن‌ها نیست.
- JVM برنامه در این Compose نیست؛ `depends_on` فعلی هیچ readinessی برای Java application فراهم نمی‌کند.

## ۴. تمام تنظیمات `pom.xml` و وابستگی‌ها

| مورد صریح | معنی و اثر | ارزیابی |
|---|---|---|
| `modelVersion: 4.0.0` و XML namespace/schema | نسخه مدل POM، نه نسخه Maven binary. | طبیعی؛ Maven واقعی از Wrapper تعیین می‌شود. |
| parent `org.springframework.boot:spring-boot-starter-parent:3.3.3` | مدیریت نسخه dependency/plugin و defaults build. | نسخه ثابت و تکرارپذیر است، اما قدیمی است؛ ارتقای هماهنگ BOM با regression test لازم است. از روی قدیمی‌بودن، CVE مشخص ادعا نمی‌کنیم. |
| `<relativePath/>` | parent از repository resolve می‌شود و جست‌وجوی parent محلی معمول غیرفعال است. | در اولین build نیاز به cache/repository دارد. |
| `groupId: ir.rahgozin` | namespace artifact. | با Java package هماهنگ است؛ security boundary نیست. |
| `artifactId/name: wallet` | نام artifact و نمایش پروژه. | نام سرویس/URL خودکار از آن نتیجه نمی‌شود. |
| `version: 0.0.1-SNAPSHOT` | نسخه توسعه‌ای artifact. | برای انتشار تولیدی بهتر است نسخه immutable و شناسه commit روشن باشد؛ SNAPSHOT قرارداد binary ثابت ندارد. |
| `description: Sample project for Java Interview` | metadata پروژه. | با سطح نمونه/تمرین پروژه سازگار است و معیار آمادگی production نیست. |
| `java.version: 21` | زبان/runtime موردنظر؛ parent آن را به compiler release منتقل می‌کند. | JDK ۲۱ برای build توصیه می‌شود؛ نسخه `java -version` میزبان را از متن POM استنتاج نکنید. |
| `maven.compiler.source: 21` و `target: 21` | سطح syntax و bytecode؛ با تنظیم release والد تکراری هستند. | سه منبع برای یک تصمیم نگهداری را سخت می‌کند؛ ترجیح یک منبع از طریق parent/release و toolchain در CI. |
| نبود `packaging` | پیش‌فرض Maven، jar. | همراه plugin Boot خروجی executable jar می‌سازد. |
| `spring-boot-maven-plugin` | بسته‌بندی Boot و goalهای اجرا؛ نسخه از parent. | `repackage` dependencyهای runtime را در jar اجرایی قرار می‌دهد؛ این Docker image برنامه نمی‌سازد مگر goal مرتبط جدا اجرا شود. |
| exclude `org.projectlombok:lombok` در plugin | Lombok از jar اجرایی حذف می‌شود. | درست است: کد تولیدشده در compile باقی می‌ماند و runtime به processor نیاز ندارد. |

| dependency | نقش و scope | نکات این پروژه |
|---|---|---|
| `spring-boot-starter-data-jpa` | compile پیش‌فرض؛ Spring Data JPA، Hibernate و زیرساخت JDBC/pool. | repository proxy و transaction management را فراهم می‌کند، اما قواعد KYC، موجودی، optimistic locking و idempotency را خودکار ایجاد نمی‌کند. |
| `spring-boot-starter-web` | MVC، embedded Tomcat، JSON و logging. | servlet/blocking است؛ reactive نیست. به‌تنهایی Spring Security یا Bean Validation کامل به برنامه اضافه نمی‌کند. |
| `spring-boot-starter-data-redis` | Spring Data Redis و Lettuce. | dependency موجود است ولی کاربرد business/limiter/cache مشاهده نشد؛ هزینه و ابهام dependency بلااستفاده. |
| `spring-kafka` | Kafka client integration و listener container. | dependency، annotation کامنت‌شده را فعال نمی‌کند؛ `@EnableKafka` اضافی در Boot معمولاً شرط لازم نیست، چون auto-configuration زیرساخت را فراهم می‌کند. مشکل فعلی disabled listener است. |
| `springdoc-openapi-starter-webmvc-ui:2.6.0` | تولید OpenAPI و Swagger UI. | مستندات runtime می‌سازد، نه validation/security. مسیرهای معمول زیر context، `/wallet/v3/api-docs` و `/wallet/swagger-ui/index.html` هستند. در محیط عمومی دسترسی باید تصمیم آگاهانه باشد. |
| `h2` با scope `runtime` | driver و موتور در اجرا/test، نه dependency مستقیم compile کد برنامه. | مناسب نمونه؛ همان موتور پایدار هدف نیست. |
| `lombok` با `optional: true` | annotation processor/کاهش boilerplate. | optional یعنی downstream consumer آن را transitively دریافت نکند، نه اینکه compile این پروژه بدون آن انجام شود. روی entity، `@Data` و equality/toString روابط نیاز به بررسی مستقل دارد. |
| `spring-boot-starter-test` با scope `test` | JUnit، Mockito، Spring Test و assertionها. | فقط در تست؛ وجود dependency نشانه پوشش کافی نیست. |
| `spring-boot-docker-compose` کامنت‌شده | **هیچ اثر فعلی ندارد**. | app با startup، این Compose را خودکار بالا نمی‌آورد. در صورت فعال‌سازی هم نام غیرمعمول `dc.yml` باید معرفی شود. |
| `spring-boot-testcontainers` کامنت‌شده | integration lifecycle و service connection آزمایشی Boot غیرفعال. | تست با سرویس واقعی از این dependency فراهم نشده. |
| `spring-kafka-test` کامنت‌شده | ابزار تست Kafka غیرفعال. | embedded Kafka و ابزارهای آن به‌واسطه این بلوک موجود نیستند. |
| `org.testcontainers:junit-jupiter` کامنت‌شده | lifecycle containerهای تست غیرفعال. | تست موجود را integration واقعی فرض نکنید. |
| `org.testcontainers:kafka` کامنت‌شده | Kafka container تست غیرفعال. | سازگاری broker/client و rebalance/retry با این پروژه آزمایش تعریف‌شده‌ای ندارد. |

### نسخه‌های مدیریت‌شده مهم

این جدول از POM محلی `spring-boot-dependencies:3.3.3` استخراج شده است؛ فقط نسخه‌هایی که POM فعلی override نکرده مبنا هستند. build با profile یا dependency override بیرونی می‌تواند متفاوت باشد.

| مؤلفه | نسخه BOM |
|---|---|
| Spring Framework | `6.1.12` |
| Hibernate ORM | `6.5.2.Final` |
| H2 | `2.2.224` |
| HikariCP | `5.1.0` |
| Spring Kafka | `3.2.3` |
| Kafka clients | `3.7.1` |
| Spring Data BOM | `2024.0.3` |
| Lettuce | `6.3.2.RELEASE` |
| Tomcat | `10.1.28` |
| Jackson BOM | `2.17.2` |
| Lombok | `1.18.34` |
| JUnit Jupiter | `5.10.3` |

مشکل نسخه‌ای واضح، ثابت‌بودن clientها در برابر `latest` بودن containerهاست. تفاوت شماره client و broker الزاماً ناسازگاری نیست؛ Kafka سازگاری بین نسخه‌ای دارد. مسئله اصلی این مخزن، پیش‌بینی‌ناپذیری image و تغییر مدل ZooKeeper/KRaft است، نه صرفاً متفاوت‌بودن اعداد.

## ۵. Maven Wrapper و فایل‌های پشتیبان

| تنظیم/فایل | معنا | خطر و توصیه |
|---|---|---|
| `.mvn/wrapper/maven-wrapper.properties` → `wrapperVersion=3.3.2` | نسخه generator/توزیع Wrapper. | با نسخه Maven build فرق دارد. |
| `distributionType=only-script` | bootstrap با scriptها، بدون نیاز به wrapper jar در مخزن. | برای اولین download ابزار شبکه و دسترسی repository لازم است؛ نبود jar ایراد نیست. |
| `distributionUrl=...apache-maven-3.9.7-bin.zip` | Maven اجرای build روی ۳٫۹٫۷ pin شده است. | running با `mvn` سیستم این pin را دور می‌زند؛ برای تکرارپذیری از `./mvnw` استفاده شود. |
| نبود `distributionSha256Sum` | checksum مستقل برای Maven distribution ثبت نشده. | HTTPS هست، ولی pin digest عرضه‌کننده لایه کنترل integrity اضافه می‌کند؛ checksum رسمی نسخه دقیق اضافه شود. |
| `mvnw` / `mvnw.cmd` | launcherهای Unix و Windows. | `JAVA_HOME`، `MAVEN_OPTS`، Maven settings و mirrorهای بیرونی روی build اثر می‌گذارند؛ این‌ها در مخزن pin نشده‌اند. |
| نبود `.mvn/jvm.config` و `maven.config` | گزینه JVM یا CLI مشترک مخصوص پروژه تعریف نشده. | heap، proxy و دیگر تنظیمات build از محیط می‌آید. |
| `.gitignore` | خروجی `target/` و فایل‌های IDE را حذف می‌کند؛ wrapper jar را در صورت وجود مجاز می‌داند. | `.env` یا فایل secret عمومی به‌طور خاص ignore نشده؛ اصل لازم، عدم commit secret است. ignore جای secret management نیست. |

روش `only-script` و checksumها در [مستندات Maven Wrapper](https://maven.apache.org/tools/wrapper/) آمده است. این پروژه toolchain یا enforcer برای الزام JDK تعریف نکرده است؛ در نتیجه pin Maven به‌تنهایی toolchain کامل و یکسان نمی‌سازد.

## ۶. پیش‌فرض‌های عملیاتی مهم خارج از YAML

| حوزه | وضعیت/پیش‌فرض قابل‌اتکا در این build | پیامد و اقدام |
|---|---|---|
| connection pool | JPA starter، HikariCP را می‌آورد؛ بدون override، سقف معمول pool ۱۰ و timeout گرفتن connection برابر ۳۰ ثانیه است. | تعداد thread وب با connection DB یکی نیست؛ تنظیم pool بر اساس ظرفیت DB و load test. timeout pool، query timeout نیست. [مرجع HikariCP](https://github.com/brettwooldridge/HikariCP#configuration-knobs-baby) |
| JDBC auto-commit | پیش‌فرض Hikari `true` است؛ Spring/JPA داخل transaction آن را مدیریت می‌کنند. | با Kafka auto commit فرق دارد؛ `@Transactional` سرویس با این default بی‌اثر نمی‌شود. مشکل، مرز تراکنش و عملیات خارج از آن است. |
| transaction isolation/timeout | مقدار صریح در service/config تعریف نشده. | isolation از driver/DB و timeout از زیرساخت می‌آید؛ invariant موجودی را با locking/constraint/طراحی transaction تضمین کنید. |
| profile | فقط یک application.yml، بدون dev/test/prod جدا. | خطر اجرای `create-drop` و show-sql در محیط اشتباه؛ profile ایمن و guard برای DB پایدار لازم است. |
| authentication/authorization | Security starter یا filter/پیکربندی احراز هویت در کد دیده نشد. | این برنامه standalone احراز هویت و کنترل مالکیت کاربر از طریق security principal فراهم نمی‌کند. وجود gateway خارجی از مخزن قابل اثبات نیست. |
| validation | validation starter و constraint/`@Valid` مؤثر برای requestها در مسیر فعلی دیده نشد. | بدنه JSON معتبر از نظر syntax لزوماً ورودی معتبر business نیست؛ amount/type/identifier باید کنترل شوند. |
| migration | Flyway/Liquibase و changelog وجود ندارد. | تاریخچه schema و rollout قابل‌پیش‌بینی نداریم. |
| observability | Actuator، metrics/tracing سفارشی و health/readiness تعریف نشده. | log شروع برنامه، سلامت DB و Kafka یا موفقیت مالی را تضمین نمی‌کند. |
| logging | `@Log4j2` در source با dependencyهای logging پیش‌فرض Boot استفاده می‌شود؛ صرف annotation به معنی اجرای Log4j2 backend نیست. | bridge ممکن است Log4j API را به logging پیش‌فرض Boot هدایت کند؛ برای تغییر backend باید dependencyها عمداً تنظیم شوند. |
| TLS/CORS/proxy | پیکربندی TLS و CORS/forwarded-header خاصی در مخزن نیست. | نبود CORS به معنی احراز هویت نیست؛ کلاینت غیرمرورگر محدودیت CORS ندارد. TLS ممکن است در ingress باشد، ولی این فایل اثباتش نمی‌کند. |
| clock/timezone | zone کسب‌وکار برای «پنج بار در روز» مشخص نشده. | روز UTC، روز تهران و پنجره rolling یکسان نیستند؛ قبل از پیاده‌سازی rate limit باید قرارداد تعریف شود. |

## ۷. ارتباط README با تنظیمات: چه چیزهایی صرفاً خواسته‌اند؟

`readme.md` هفت قاعده کسب‌وکار را بیان می‌کند: چند حساب برای مشتری، یک مالک برای حساب، تفاوت SAVINGS و CHECKING، چند تراکنش، deposit/withdrawal، الزام KYC و حداکثر پنج استعلام موجودی در روز. هیچ‌یک از این‌ها با داشتن Kafka/Redis/JPA در POM خودبه‌خود اجرا نمی‌شود.

به‌خصوص KYC به consumer فعال و مسیر صحیح update مشتری نیاز دارد؛ «پنج بار در روز» به limiter اتمیک با کلید مشتری و مرز روز مشخص نیاز دارد. وجود Redis container در فایل نمی‌تواند مدرک اجرای limiter باشد. Mermaid کوچک README، ارتباط مفهومی entityها را نشان می‌دهد، نه cascade، constraints، امنیت یا transaction boundary واقعی. تطبیق جزئی قواعد با source باید در گزارش معماری/دامنه کنار این سند خوانده شود.

## ۸. ترتیب پیشنهادی تصمیم‌ها

۱. ابتدا روشن‌کردن correctness دامنه: پول و علامت عملیات، KYC، SAVINGS، مالکیت، idempotency، جلوگیری از race و ثبت حسابداری. هیچ tuning زیرساختی جای این مرحله نیست.

۲. جداکردن profileها و امن‌کردن persistence: DB پایدار، migration، حذف `create-drop` از محیط پایدار، credentials بیرونی و خاموش‌کردن SQL حساس.

۳. روشن‌کردن قرارداد Kafka: event schema/id/version، listener فعال با injection صحیح، deserialize معتبر، error handler و DLT، مصرف idempotent و آزمایش crash/replay. بعد درباره interval، partition و concurrency تصمیم بگیریم.

۴. بازطراحی Compose تکرارپذیر: pin image/digest، تصمیم ZooKeeper/KRaft، listener قابل‌دسترسی، healthcheck، persistence و محدودکردن پورت‌ها. این کار ابتدا برای local انجام شود و ادعای production-ready نداشته باشد.

۵. تصمیم آگاهانه درباره Redis/cache: اگر فقط limiter نیاز است همان را اتمیک طراحی کنید؛ cache موجودی را بدون invalidation و سازگاری تراکنشی اضافه نکنید. dependencyهای بی‌مصرف حذف یا کاربردشان روشن شود.

۶. افزودن observability و تست failure: lag، retry/DLT، latency، pool saturation، وضعیت DB، خطاهای business، duplicate request و هم‌زمانی. اندازه pool و timeoutها را پس از مشاهده اندازه بگیرید.

## ۹. شواهد و حدود اطمینان

فایل‌های مرجع این بررسی: `src/main/resources/application.yml`، `src/main/java/ir/rahgozin/wallet/infrastructure/config/AppConfig.java`، `src/main/java/ir/rahgozin/wallet/infrastructure/kafka/CustomerVerificationListener.java`، `CustomerVerificationService.java`، `WebApplication.java`، `dc.yml`، `pom.xml`، `.mvn/wrapper/maven-wrapper.properties`، `.gitignore` و `readme.md`.

برای پیش‌فرض‌ها، POM محلی BOM نسخه ۳٫۳٫۳ و bytecode `KafkaProperties`، `KafkaProperties.Consumer` و `ConsumerCoordinator` از jarهای همان نسخه بررسی شدند. مستندات نسخه ۳٫۳ ممکن است آخرین patch آن شاخه را نمایش دهند؛ اعداد مهم Kafka و dependencyها از artifact محلی نسخه پروژه گرفته شده‌اند. image `latest` resolve/pull نشده و این سند ادعای اجرای موفق Compose فعلی ندارد. خروجی runtime، تست و APIها باید از گزارش اجرای همراه این بررسی خوانده شوند.
