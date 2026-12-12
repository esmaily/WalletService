# راهنمای Kafka و KYC

این سند وضعیت پیاده‌سازی فعلی را توضیح می‌دهد. Kafka در `dc.yml` تک‌broker و بدون TLS/SASL است و برای **توسعهٔ محلی** در نظر گرفته شده است؛ برای محیط واقعی ابتدا authentication، ACL، TLS، replication، retention، نظارت و ذخیره‌سازی پایدار لازم است.

## معماری و قرارداد پیام

```text
KYC producer -> customer_verification_topic -> wallet listener -> تراکنش DB مشتری
                                      خطا -> retry -> customer_verification_topic.DLT
```

هر پیام value از نوع UTF-8/JSON است. `identifierType` و `identifierValue` اجباری و string هستند؛ `verified` باید boolean واقعی و اجباری باشد. حذف `verified` یا ارسال رشته `"false"` مجاز نیست. دو شکل پذیرفته‌شده:

```json
{"identifierType":"ID","identifierValue":"123","verified":true}
```

```json
{"identifierType":"NATIONAL_CODE","identifierValue":"0012345678","verified":false}
```

`ID` باید شناسهٔ عددی مثبت و موجود مشتری باشد، نه UUID حساب. مقدار national code دقیقاً با فیلد `customer.national_code` مقایسه می‌شود. از یک key پایدار و یکسان برای همهٔ رویدادهای یک مشتری استفاده کنید؛ Kafka ترتیب را فقط در یک partition تضمین می‌کند. قرارداد فعلی event version، event ID و محافظت در برابر پیام قدیمی ندارد؛ تغییر partition/key، replay از DLT یا تولید رویدادهای ناسازگار می‌تواند وضعیت قدیمی را پس از جدید اعمال کند. برای production به نسخهٔ ترتیبی در منبع و بررسی اتمیک آن در DB نیاز است.

اعمال پشت‌سرهم یک payload یکسان، وضعیت را دوباره به همان مقدار می‌گذارد، ولی این به معنی ثبت event ID یا محافظت در برابر replay پیام قدیمی نیست. اگر یک کد ملی چند Customer داشته باشد، query یکتایی شکست می‌خورد؛ uniqueness و چرخهٔ حیات مشتری هنوز باید اصلاح شود.

## تنظیمات و رفتار offset

| تنظیم | مقدار پیش‌فرض | اثر |
|---|---|---|
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9090` | آدرس bootstrap از میزبان. برنامه در شبکهٔ Compose باید `broker:9092` بگیرد. |
| `KAFKA_CONSUMER_GROUP_ID` | `wallet-kyc-v1` | گروه و offset مصرف‌کننده. تغییر گروه باعث شروع طبق `auto-offset-reset` می‌شود. |
| `KAFKA_KYC_TOPIC` | `customer_verification_topic` | نام topic؛ DLT برابر نام topic به‌علاوه `.DLT` است. |
| `KAFKA_KYC_PARTITIONS` | `1` | تعداد partition در درخواست ساخت topic و DLT؛ DLT باید حداقل به تعداد partitionهای واقعی topic اصلی partition داشته باشد. |
| `KAFKA_KYC_REPLICAS` | `1` | replication factor هنگام ساخت topic؛ ۱ فقط برای broker تک‌نودی توسعه است. |
| `enable-auto-commit` | `false` | consumer خودش بر اساس تایمر offset را commit نمی‌کند. |
| `ack-mode` | `record` | بعد از بازگشت موفق listener، container offset رکورد را commit می‌کند. |
| `auto-offset-reset` | `earliest` | فقط هنگامی که offset معتبری برای partition و گروه موجود نیست، مصرف از قدیمی‌ترین رکورد موجود شروع می‌شود. |
| serialization | String برای key و value | JSON در listener اعتبارسنجی می‌شود؛ type header یا trusted packages لازم نیست. |
| producer | `acks=all` و idempotence | برای انتشار DLT؛ با broker تک‌نودی به‌تنهایی تحمل خرابی نمی‌سازد. |

Beanهای `NewTopic` درخواست ساخت topic و DLT را هنگام شروع برنامه به KafkaAdmin می‌دهند. ساخت آن‌ها به broker در دسترس و مجوز ساخت topic بستگی دارد. برای topic از قبل موجود، تعداد partition و replication واقعی، retention و تنظیمات broker را جداگانه بررسی کنید؛ تغییر replication صرفاً با تغییر env این فایل تضمین نمی‌شود.

listener همگام است: سرویس KYC قبل از برگشت listener، تراکنش DB را commit می‌کند. پس از آن container offset را commit می‌کند. اگر برنامه پس از commit دیتابیس و قبل از commit offset متوقف شود، همان پیام ممکن است دوباره پردازش شود؛ یکسان‌بودن مقدار نهایی برای تکرار پیاپی کمک می‌کند، اما **exactly-once اتمیک بین Kafka و DB نداریم**. مرجع: [Spring Kafka: listener container و commit](https://docs.spring.io/spring-kafka/reference/kafka/receiving-messages/message-listener-container.html).

## خطا، retry و DLT

- JSON نامعتبر، نوع نامعتبر، فیلد اجباری ناموجود یا `ID` نامعتبر به `InvalidKycEventException` تبدیل می‌شود و بدون retry به DLT فرستاده می‌شود.
- سایر خطاها، از جمله DB و مشتری پیدا‌نشده، دو بار با فاصلهٔ ۱ ثانیه retry می‌شوند؛ پس از سه تلاش ناموفق، رکورد به DLT منتقل می‌شود. مشتری ناموجود پس از این بازه برای همیشه در صف اصلی منتظر نمی‌ماند؛ رسیدگی به DLT ضروری است.
- DLT شامل key و value اصلی و headerهای خطاست و باید دسترسی و retention مناسب دادهٔ شخصی داشته باشد. partition مبدأ حفظ می‌شود. اگر انتشار DLT شکست بخورد، recovery موفق اعلام نمی‌شود؛ رکورد دوباره در مسیر پردازش/بازیابی قرار می‌گیرد. [Spring Kafka: error handling و تأیید ارسال DLT](https://docs.spring.io/spring-kafka/reference/kafka/annotation-error-handling.html).
- پس از recovery موفق، پردازش می‌تواند جلو برود. replay دستی DLT بدون توجه به ترتیب می‌تواند تصمیم قدیمی KYC را دوباره اعمال کند.

## اجرای محلی

از ریشهٔ پروژه:

```bash
docker compose -f dc.yml up -d broker
./mvnw spring-boot:run
```

Compose از `apache/kafka:3.8.0` و `zookeeper:latest` استفاده می‌کند. به‌دلیل فرمت پیش‌فرض KRaft در دستور استاندارد image Apache، broker مستقیماً با `docker/kafka/server-zookeeper.properties` در حالت ZooKeeper اجرا می‌شود. اتصال برنامه روی میزبان `localhost:9090`، اتصال کلاینت داخل شبکهٔ Docker `broker:9092`، اتصال داخلی broker به ZooKeeper برابر `zookeeper:2181` و پورت ZooKeeper از میزبان `localhost:22181` است. AKHQ در `http://localhost:8084` به `broker:9092` متصل می‌شود. broker پس از healthy شدن ZooKeeper آغاز می‌شود؛ `depends_on` مربوط به AKHQ، آماده‌بودن کامل broker را تضمین نمی‌کند. قبل از ارسال پیام وضعیت broker و ساخته‌شدن topicها را بررسی کنید:

```bash
docker compose -f dc.yml exec broker /opt/kafka/bin/kafka-topics.sh \
  --bootstrap-server broker:9092 --list
```

پس از ساخت مشتری از API، `customer.id` واقعی را از H2 Console پیدا کنید. مثال زیر تنها یک پیام آزمایشی به مشتری با ID عددی `1` ارسال می‌کند؛ مقدار را با شناسهٔ واقعی همان اجرای برنامه جایگزین کنید:

```bash
printf '%s\n' 'customer-1:{"identifierType":"ID","identifierValue":"1","verified":true}' | \
  docker compose -f dc.yml exec -T broker /opt/kafka/bin/kafka-console-producer.sh \
    --bootstrap-server broker:9092 --topic customer_verification_topic \
    --property parse.key=true --property key.separator=:
```

سپس با H2 Console همان پردازش برنامه `SELECT id, national_code, is_verified FROM customer;` را بررسی کنید. برای مشاهدهٔ پیام‌های ناموفق در محیط آزمایشی:

```bash
docker compose -f dc.yml exec broker /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server broker:9092 --topic customer_verification_topic.DLT \
  --from-beginning --property print.key=true
```

**H2 حافظه‌ای است و `create-drop` دارد.** با restart، مشتریان پاک می‌شوند ولی offsetهای Kafka ممکن است باقی بمانند؛ بنابراین Kafka خودکار وضعیت از‌دست‌رفتهٔ DB را بازسازی نمی‌کند. `earliest` هم offset ذخیره‌شده را نادیده نمی‌گیرد. روی دادهٔ واقعی قبل از reset گروه یا replay باید سیاست بازیابی، ترتیب و idempotency مشخص شود.

## محدودهٔ تست

تست integration، listener واقعی را مستقیماً فراخوانی می‌کند و روی H2 ذخیره‌سازی، DTO validation، دو identifier، تکرار متوالی و exception را بررسی می‌کند. تست جداگانه با Kafka `MockProducer`، هدایت به DLT، دو retry و شکست ارسال DLT را بررسی می‌کند. این‌ها **تست broker واقعی، commit offset، rebalance یا ارتباط شبکه نیستند**. ارتباط broker واقعی در بررسی تنظیمات بعدی تأیید شد؛ جزئیات آن در بخش «بررسی پورت‌ها» آمده است. آزمون end-to-end پردازش KYC، commit offset و failure روی broker واقعی و DB هدف همچنان لازم است.

## اصلاحات باقی‌مانده پس از این مرحله

1. اعمال الزام KYC در credit/debit؛ در حال حاضر صرف تغییر `isVerified` به معنی جلوگیری از عملیات مالی مشتری تأییدنشده نیست.
2. حل ordering و replay با event ID، نسخهٔ ترتیبی هر مشتری، منبع معتبر، DB پایدار و سیاست بررسی اتمیک event؛ Kafka و DB اتمیک نشده‌اند.
3. احراز هویت producer، TLS، ACL، topic provisioning کنترل‌شده، replication مناسب و نظارت بر lag، DLT و خرابی ارسال.
4. تست واقعی با broker، از جمله restart، rebalance، قطع DB، خرابی DLT و مقایسه offset قبل و بعد.
5. رفع یکتایی/ایجاد مجدد Customer با کد ملی، و تعریف برخورد قابل اتکا با پیام زودتر از ساخت مشتری.
6. حل مسائل مستقل مالی و API: استفاده از decimal پایدار برای پول، کنترل مالکیت، rule نوع حساب، rate limit روزانه و notification با outbox.

## بررسی پورت‌ها (۱۲ دسامبر ۲۰۲۶)

- Compose با `docker compose -f dc.yml config --quiet` بررسی شد و معتبر بود.
- ZooKeeper با `zkServer.sh status` سالم شد. دستور `srvr` از `127.0.0.1:22181` نسخهٔ image موجود `3.9.2` و حالت standalone را برگرداند. tag فعلی `latest` ثابت نیست و ممکن است در pull بعدی به نسخهٔ دیگری اشاره کند.
- broker از داخل شبکه با `broker:9092` به `kafka-broker-api-versions.sh` پاسخ داد. znode ثبت broker در ZooKeeper شامل هر دو آدرس `INTERNAL://broker:9092` و `EXTERNAL://localhost:9090` بود.
- `AdminClient` نسخهٔ 3.7.1 از پردازش میزبان با `localhost:9090` به broker متصل شد و metadata همان `localhost:9090` را برگرداند.
- AKHQ روی پورت 8084 اجرا شد و `GET /api/local/topic` پاسخ 200 داد. این تست، تولید و مصرف پیام KYC را تأیید نمی‌کند.
- Kafka logs در `/tmp/kafka-logs` داخل container نگه‌داری می‌شوند و volume پایدار صریحی وجود ندارد؛ پس از حذف یا بازسازی container نباید حفظ داده و offset را تضمین‌شده فرض کرد. از `docker compose down -v` برای پاک‌کردن داده‌های آزمایشی بدون تصمیم قبلی استفاده نکنید.
