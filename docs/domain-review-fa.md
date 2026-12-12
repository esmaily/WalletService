> این گزارش snapshot بررسی اولیه است؛ برای اصلاحات بعدی Kafka، [راهنمای فعلی](kafka-kyc-fa.md) را بخوانید.

# بررسی عمیق منطق کیف پول، مدل داده، KYC و آزمون‌ها

تاریخ بررسی: ۲۰۲۶-۱۲-۱۲. این گزارش وضعیت فعلی سورس را توصیف می‌کند؛ پیشنهادهای اصلاحی در برنامه اعمال نشده‌اند. شدت `P1` یعنی پیش از استفاده واقعی باید برطرف شود، `P2` یعنی نقص مهم پایداری/کارایی/قابلیت نگهداری. «قطعی در سورس»، «بازتولیدشده» و «ریسک مشروط» از هم جدا شده‌اند. نتایج اجرای HTTP و تنظیمات محیط در گزارش اصلی بررسی پروژه آمده‌اند.

## ۱. نقشه کلاس‌ها و مسیر داده

```mermaid
flowchart LR
    HTTP[HTTP request] --> Controller[WalletController]
    Controller --> Convert[ConversionService + Converter]
    Convert --> Command[Command]
    Command --> Service[WalletService]
    Service --> Repo[AccountRepository]
    Repo --> DB[(H2 / JPA)]
    Service --> Notification[NotificationService]
    Notification --> Async[CompletableFuture]
    Async --> Messages[MessageRepository]
    Messages --> DB
    Listener[CustomerVerificationListener - disabled] --> KYC[CustomerVerificationService]
    KYC --> Customers[CustomerRepository]
    Customers --> DB
```

| جزء | مسئولیت موجود | نکته معماری |
|---|---|---|
| `infrastructure.api` | دریافت HTTP، تبدیل درخواست، شمارش درخواست موجودی | منطق rate limit داخل Controller قرار گرفته؛ adapter HTTP فقط انتقال‌دهنده نیست. |
| `application.wallet` | ساخت حساب، واریز، برداشت، موجودی، فهرست تراکنش | entity، repository و use case در یک package قرار دارند؛ جداسازی لایه‌ها کامل نیست. |
| `application.customer` | مدل مشتری و repository | ایجاد مشتری فعلاً داخل `WalletService` انجام می‌شود. |
| `application.customer.kyc` | تغییر وضعیت احراز هویت | فعلاً dependency این سرویس تزریق نشده است. |
| `application.common` | شناسه مشترک entityها، ذخیره پیام | `NotificationService` فقط پیام PENDING ذخیره می‌کند؛ ارسال SMS یا worker در مخزن وجود ندارد. |
| `command` | ورودی عملیات تغییر داده | commandها POJO قابل تغییرند و اعتبارسنجی ندارند. |
| `query` | ورودی عملیات خواندن | `TransactionQuery` فیلترهای مبلغ/جهت دارد؛ Controller فقط customerId را پر می‌کند و سرویس هنوز پیاده نشده است. |
| `dto` | شکل خروجی عملیات | قرارداد شناسه‌ها بین DTOها یکسان نیست و `CreditAccountDTO` getter ندارد. |

این پروژه یک برنامه Spring Boot لایه‌بندی‌شده کوچک است. وجود package به نام application آن را خودبه‌خود به Clean/Hexagonal Architecture تبدیل نمی‌کند: repository مستقیماً از `JpaRepository` ارث می‌برد و entityها همزمان مدل برنامه و نگاشت دیتابیس هستند. برای اندازه فعلی این ساده‌سازی قابل فهم است، اما invariant مالی نباید بین Controller و mapping و entity پخش شود.

## ۲. مدل داده و معنی تک‌تک نگاشت‌های مهم

```mermaid
erDiagram
    CUSTOMER ||--o{ ACCOUNT : owns
    ACCOUNT ||--o{ TRANSACTION : records
    CUSTOMER {
        bigint id PK
        string national_code
        string mobile
        boolean is_verified
        boolean is_deleted
    }
    ACCOUNT {
        bigint id PK
        string number
        enum type
        bigint owner_id FK
        string issue_date
    }
    TRANSACTION {
        bigint id PK
        string request_id UK
        bigint account_id FK
        string direction
        double amount
    }
    MESSAGE {
        bigint id PK
        string number
        string message
        enum status
    }
```

نمودار، رابطه منطقی را نشان می‌دهد. اجباری بودن owner در نگاشت `Account` تعریف نشده، ولی `Transaction.account` با `optional=false` اجباری است. `Message` هیچ foreign key به مشتری، حساب یا تراکنش ندارد.

| نگاشت/فیلد | رفتار فعلی | خطر و توصیه |
|---|---|---|
| `AbstractEntity.@MappedSuperclass` | فیلدهای کلاس پایه وارد جدول هر entity می‌شوند؛ خود کلاس پایه جدول مستقلی ندارد. | فقط `id` مشترک است؛ version و زمان‌های audit مشترک وجود ندارند. |
| `@Id @GeneratedValue(IDENTITY) Long id` | شناسه عددی دیتابیس برای هر entity | این شناسه با `Account.number` فرق دارد. در API نام‌گذاری باید این تفاوت را نشان دهد. |
| `Account.number: String` | UUID در constructor و بار دیگر در createAccount ساخته می‌شود. | `unique`، `nullable=false` و تغییرناپذیری تعریف نشده. احتمال برخورد UUID کم است، اما تضمین یکتایی و جلوگیری از تغییر شناسه باید در DB هم باشد. تولید دوباره UUID اضافه و گیج‌کننده است. |
| `Account.type` | enum با `CHECKING` و `SAVING` | `@Enumerated(STRING)` ندارد؛ در JPA 3.1 نگاشت پیش‌فرض ordinal است. جابه‌جایی ترتیب enum معنی داده قدیمی را تغییر می‌دهد. |
| `Account.transactions @OneToMany(mappedBy="account")` | سمت معکوس رابطه؛ FK را فیلد `Transaction.account` نمایندگی می‌کند. fetch پیش‌فرض LAZY؛ cascade تعریف نشده است. | اضافه‌کردن عضو جدید به Set تضمین persist شدن آن نیست. برای تاریخچه بلند، بارگذاری کامل collection هزینه زیادی دارد. |
| `Account.owner @ManyToOne(EAGER)` | مشتری هنگام load حساب باید قابل دسترسی باشد؛ `owner_id` FK است. | cascade ندارد؛ مشتری جدید خودکار ذخیره نمی‌شود. EAGER تضمین نمی‌کند یک JOIN واحد اجرا شود و می‌تواند query اضافه بسازد. owner اجباری نشده است. |
| `Account.issueDate: String` | فیلدی با دسترسی package، بدون مقداردهی در createAccount | تاریخ ساخت عملاً ثبت نمی‌شود؛ String قرارداد timezone/format ندارد. از `Instant` و سیاست مشخص زمان استفاده شود. |
| `Transaction.requestId @Column(unique=true)` | یکتایی مقدار در سطح جدول | nullable است، به حساب/عملیات scope نشده، پاسخ درخواست قبلی ذخیره نمی‌شود. این annotation به‌تنهایی idempotency نیست. |
| `Transaction.account @ManyToOne(optional=false)` | هر تراکنش باید حساب داشته باشد؛ owning side و FK `account_id` | fetch پیش‌فرض EAGER است؛ واکشی گروهی تراکنش‌ها بعداً می‌تواند حساب/مالک را هم بارگذاری کند. |
| `Transaction.direction: String` | مقدارهای تولیدشده `credit` و `debit` | enum یا check constraint ندارد؛ تست‌ها از `deposit` و `withdrawal` استفاده کرده‌اند. معنی دامنه استاندارد نشده است. |
| `Transaction.amount: Double` | مقدار پول با floating point و nullable | دقت اعشاری، null و مقدار نامعتبر؛ هیچ قید positivity/scale/currency وجود ندارد. |
| `Customer.nationalCode` | فقط `nullable=false` | نه یکتا است و نه طول/فرمت/checksum کنترل می‌شود. چند رکورد هم‌کد ملی می‌تواند query تک‌نتیجه‌ای KYC را خراب کند. |
| `Customer.mobile` | فقط `nullable=false` | رشته خالی/نامعتبر و فرمت‌های معادل پذیرفته می‌شوند؛ normalization لازم است. |
| `Customer.firstName/lastName/age` | nullable، age اصلاً در createAccount مقداردهی نمی‌شود. | قاعده کسب‌وکار سن یا نام در این پروژه وجود ندارد. |
| `Customer.isVerified/isDeleted` | boolean اولیه false | عملیات مالی این دو flag را نمی‌خوانند. `isDeleted` به‌تنهایی soft delete پیاده نمی‌کند. |
| `Message.status` | enum با `PENDING/SENT/FAILED`، بدون `@Enumerated` | ordinal به ترتیب اعضا وابسته است؛ هیچ مسیری برای انتقال به SENT/FAILED وجود ندارد. |
| `Message.number/message` | داده خام، nullable و بدون ارتباط با عملیات | ارتباط audit و dedup ارسال ممکن نیست؛ retention و حد طول باید مشخص شود. |

منابع نگاشت: [AbstractEntity:10](/home/jeffry/Documents/BlueKeef/src/main/java/ir/rahgozin/wallet/application/common/AbstractEntity.java:10)، [Account:13](/home/jeffry/Documents/BlueKeef/src/main/java/ir/rahgozin/wallet/application/wallet/Account.java:13)، [Transaction:9](/home/jeffry/Documents/BlueKeef/src/main/java/ir/rahgozin/wallet/application/wallet/Transaction.java:9)، [Customer:12](/home/jeffry/Documents/BlueKeef/src/main/java/ir/rahgozin/wallet/application/customer/Customer.java:12)، [Message:7](/home/jeffry/Documents/BlueKeef/src/main/java/ir/rahgozin/wallet/application/common/Message.java:7). پیش‌فرض‌های annotationها و قواعد persist در [مشخصات Jakarta Persistence 3.1](https://jakarta.ee/specifications/persistence/3.1/jakarta-persistence-spec-3.1) مستند شده‌اند.

تمام entityها setter عمومی دارند. در یک مدل مالی این امکان را می‌دهد که شماره حساب، مالک، مبلغ و جهت تراکنش پس از ایجاد عوض شوند. پیشنهاد: تغییر وضعیت فقط از متدهای دامنه کنترل‌شده، و رکوردهای مالی تا حد ممکن append-only باشند؛ اصلاح مالی از طریق عملیات جبرانی با ردپای audit انجام شود.

## ۳. `WalletService`، قدم‌به‌قدم و نقاط شکست

### ساخت حساب — P1

در نسخهٔ اولیه حساب و Customer ساخته می‌شدند ولی فقط `accountRepository.save(account)` فراخوانی می‌شد. رابطهٔ owner cascade ندارد؛ آزمایش HTTP خطای `TransientPropertyValueException` داد.

**اصلاح انجام‌شده:** `CustomerRepository.save` ابتدا مشتری را ذخیره می‌کند و `@Transactional` روی create باعث می‌شود ایجاد مشتری و حساب در یک واحد کاری commit یا rollback شوند. تست integration با H2 ذخیرهٔ رابطه و rollback هنگام نوع نامعتبر را بررسی می‌کند. هنوز یافتن/استفاده از مشتری موجود، constraint یکتایی و کنترل رقابت در ساخت مشتری پیاده نشده است.

جزئیات دیگر:

- `AccountType.valueOf` فقط رشته دقیق `CHECKING` یا `SAVING` را قبول می‌کند؛ lowercase، مقدار ناشناخته یا null به خطا می‌رسد. این خطا باید به پاسخ ورودی نامعتبر نگاشت شود، نه خطای نامشخص سرور.
- در هر درخواست مشتری تازه ساخته می‌شود؛ reuse مشتری با کد ملی موجود وجود ندارد.
- `Set.of()` در خط ۴۱ immutable است. اگر همان object در حافظه reuse شود یا mock آن را برگرداند، add شکست می‌خورد. این ادعا به همه درخواست‌های JPA تعمیم داده نمی‌شود؛ entity بارگذاری‌شده می‌تواند collection مدیریت‌شده Hibernate داشته باشد.
- فقط شماره UUID حساب برمی‌گردد؛ شناسه مشتری که balance می‌خواهد در پاسخ نیست. مسیر استفاده مشتری API کامل نیست.

### واریز — P1

در [WalletService:48](/home/jeffry/Documents/BlueKeef/src/main/java/ir/rahgozin/wallet/application/wallet/WalletService.java:48) حساب با شماره UUID پیدا می‌شود، Transaction جدید ساخته و به Set اضافه می‌شود، پیام موفقیت schedule می‌شود و Account ذخیره می‌شود.

| مرحله | اشکال دقیق |
|---|---|
| `findByNumber` | خروجی nullable است. نبود حساب به NPE در استفاده بعدی می‌رسد؛ `Optional` یا exception دامنه لازم است. |
| ساخت تراکنش | مبلغ و requestId اعتبارسنجی نمی‌شوند؛ وضعیت مالک و مجوز caller بررسی نمی‌شود. |
| `transactions.add` | collection ممکن است در حافظه immutable/null باشد؛ رابطه دوطرفه `@Data` هم recursion دارد. |
| persist | Transaction جدید repository یا `EntityManager.persist` ندارد؛ رابطه Account.transactions نیز cascade ندارد. save حساب جای persist صریح فرزند را نمی‌گیرد. |
| notification | قبل از تأیید commit، متن «successfully processed» schedule می‌شود. |
| خروجی | `CreditAccountDTO` فقط `@AllArgsConstructor` دارد؛ private field بدون getter برای serialization معمول Jackson مشکل ایجاد می‌کند. |

صرف دیدن `@Transactional` تضمین درستی مالی نیست؛ فقط عملیات مشارکت‌کننده در همان تراکنش DB را یکپارچه می‌کند. persistence اشتباه، مبلغ نامعتبر، پاسخ تکراری و پیام روی thread دیگر با آن حل نمی‌شوند.

### برداشت — P1

[WalletService:72](/home/jeffry/Documents/BlueKeef/src/main/java/ir/rahgozin/wallet/application/wallet/WalletService.java:72) تقریباً همان مسیر واریز را دارد، اما ورودی `accountNumber` از نوع Long است و به `findById` می‌رود. در نتیجه «شماره حساب» واریز UUID است، ولی «شماره حساب» برداشت کلید اصلی DB است. این اختلاف در commandها و DTO موجودی هم دیده می‌شود؛ باید `accountId` و `accountNumber` جدا و قرارداد public یکنواخت شود.

در این متد هیچ بررسی موجودی کافی، مثبت بودن مبلغ، سقف برداشت، وضعیت KYC، حذف‌شدن مشتری یا مالکیت وجود ندارد. اگر موانع فنی پیشین رفع شوند، برداشت با مبلغ دلخواه به لایه ثبت خواهد رسید. در مسیر HTTP فعلی علاوه بر این موارد، converter درخواست برداشت وجود ندارد؛ رفع converter به‌تنهایی سرویس را صحیح نمی‌کند.

نبود قفل یا `@Version` در کنار نبود invariant مالی، آمادگی همزمانی را نشان نمی‌دهد. با مدل فعلی که balance field ندارد، نباید بدون آزمایش ادعا کرد حتماً «lost update روی موجودی» رخ می‌دهد. سناریوی موردنیاز پس از پیاده‌سازی کنترل موجودی این است: دو برداشت همزمان هر دو موجودی ۱۰۰ را بخوانند، هر دو ۸۰ را مجاز تشخیص دهند و هر دو ثبت شوند. باید invariant با روش مشخص، مثلاً lock روی حساب یا update شرطی balance/version، در DB محافظت شود و retry محدود داشته باشد.

### موجودی — P1 برای صحت، P2 برای کارایی

[WalletService:94](/home/jeffry/Documents/BlueKeef/src/main/java/ir/rahgozin/wallet/application/wallet/WalletService.java:94) تمام حساب‌های دیتابیس را می‌خواند، در Java براساس owner.id فیلتر می‌کند و تمام `amount`ها را با هم جمع می‌زند. جهت تراکنش اصلاً مصرف نمی‌شود. نمونه قطعی تست: ۱۰ واریز ۱۰٬۰۰۰ و ۵ برداشت ۱۰٬۰۰۰ باید ۵۰٬۰۰۰ بدهند، ولی کد ۱۵۰٬۰۰۰ می‌دهد.

جزئیات اثر:

- عدد `number` خروجی، `account.id` است نه `account.number`؛ نام خروجی گمراه‌کننده است.
- همه حساب‌ها و مالکان مربوط خوانده می‌شوند، حتی برای پرسش یک مشتری؛ سپس برای حساب‌های مشتری collection تراکنش‌ها خوانده می‌شود. این ساختار با رشد داده هزینه حافظه و query اضافی دارد.
- این service مرز read-only transaction ندارد. در HTTP فعلی `open-in-view=true` می‌تواند lazy loading را ممکن کند؛ فراخوانی از job/consumer یا خاموش‌کردن OSIV ممکن است LazyInitializationException ایجاد کند.
- جمع double برای پول دقیق نیست؛ null amount هنگام unboxing می‌تواند NPE بدهد.
- اگر داده نامعتبر owner=null وارد شود، کل inquiry می‌تواند fail شود؛ نگاشت owner آن را در DB اجباری نکرده است.

پیشنهاد: query مخصوص customerId با projection و aggregate در DB، قرارداد واحد direction/sign، مبلغ دقیق و یک مرز خواندن مشخص. index متناسب با مسیرهای `owner_id` و `account_id` باید در migration بررسی شود؛ ادعا نمی‌شود هیچ index ضمنی‌ای در DB فعلی ساخته نشده است.

### فهرست تراکنش‌ها — P1

[WalletService:106](/home/jeffry/Documents/BlueKeef/src/main/java/ir/rahgozin/wallet/application/wallet/WalletService.java:106) همیشه `Collections.emptyList()` برمی‌گرداند. مشتری با تاریخچه واقعی نیز پاسخ خالی می‌گیرد؛ این پاسخ موفق HTTP به معنی نتیجه واقعی query نیست.

پیاده‌سازی لازم: محدودکردن به حساب‌های مجاز caller، فیلتر مبلغ و جهت، بازه زمانی، pagination و ترتیب پایدار مثل `(createdAt,id)`. DTO فعلی فقط account و amount دارد؛ برای ردیابی، حداقل شناسه تراکنش، direction، زمان و reference لازم است. از بازگرداندن entity با graph دوطرفه خودداری شود.

## ۴. `@Data` روی Entityها: recursion واقعی، نه صرفاً سلیقه کدنویسی — P1

[Account:13](/home/jeffry/Documents/BlueKeef/src/main/java/ir/rahgozin/wallet/application/wallet/Account.java:13) و [Transaction:9](/home/jeffry/Documents/BlueKeef/src/main/java/ir/rahgozin/wallet/application/wallet/Transaction.java:9) هر دو `@Data` دارند. Lombok علاوه بر getter/setter، `equals/hashCode/toString` را بر اساس فیلدهای کلاس تولید می‌کند. [مستند Data](https://projectlombok.org/features/Data) و [EqualsAndHashCode](https://projectlombok.org/features/EqualsAndHashCode).

در bytecode کامپایل‌شده پروژه با `javap` این زنجیره تأیید شد:

```text
Account.hashCode()
  -> Account.transactions.hashCode()
     -> Transaction.hashCode()
        -> Transaction.account.hashCode()
           -> ...
```

بازتولید مستقل با کلاس‌های خود پروژه، بدون Spring/JPA و بدون تغییر application code:

```java
Account account = new Account();
account.setTransactions(new HashSet<>());
account.getTransactions().add(new Transaction("r1", account, "credit", 100.0));
account.getTransactions().add(new Transaction("r2", account, "credit", 25.0));
```

خروجی آزمایش: افزودن اول موفق، افزودن دوم `StackOverflowError`؛ `account.toString()` هم با یک تراکنش `StackOverflowError` داد. این آزمایش رفتار object graph را اثبات می‌کند؛ برای تعیین اولین نقطه شکست در Hibernate باید persistence probe جداگانه را دید.

مشکل دوم، mutable بودن فیلدهای داخل hash است: پس از افزودن به HashSet، تغییر مبلغ/وضعیت/مالک hash را عوض می‌کند و قرارداد collection به هم می‌خورد. سوم، equals تولیدشده برای subclassها به‌صورت پیش‌فرض `id` superclass را لحاظ نمی‌کند؛ دو Customer با id متفاوت ولی سایر داده‌های برابر ممکن است برابر محسوب شوند. با `callSuper=true` بدون طراحی identity نیز مسئله lifecycle و idهای null خودکار حل نمی‌شود.

پیشنهاد: entityها `@Getter/@Setter` محدود داشته باشند؛ equality و identity آگاهانه طراحی شود؛ رابطه‌ها و اطلاعات حساس از `toString` خارج شوند. استفاده صرف از `@EqualsAndHashCode.Exclude` برای یک رابطه، سایر ریسک‌های mutable field و هویت را کامل برطرف نمی‌کند.

## ۵. پول، جهت تراکنش و idempotency

`Double` انتخاب نامناسبی برای مقدار مالی دقیق است. برای مبلغی که واحد کوچک‌ترین جزء مشخص دارد، `long` در همان واحد، یا `BigDecimal` با precision/scale و rounding صریح مناسب است. باید قرارداد ریال/تومان یا currency مشخص شود؛ الان هیچ فیلدی واحد پول را بیان نمی‌کند. تبدیل باید از متن اعشاری انجام شود، نه `new BigDecimal(double)`.

جهت و علامت باید یک قرارداد داشته باشند: یا amount مثبت و direction از enum، یا مقدار signed با invariant روشن. اکنون سرویس `credit/debit` تولید می‌کند، تست‌ها `deposit/withdrawal` می‌سازند و balance هیچ‌کدام را نمی‌خواند. افزودن یک شرط بر اساس فقط یکی از این واژگان می‌تواند داده دیگر را اشتباه حساب کند.

`requestId` در entity unique است، اما API واریز اصلاً فیلد requestId ندارد و converter هم آن را تنظیم نمی‌کند: [CreditAccountRequest:7](/home/jeffry/Documents/BlueKeef/src/main/java/ir/rahgozin/wallet/infrastructure/api/resources/CreditAccountRequest.java:7)، [CreaditAccountRequestConverter:10](/home/jeffry/Documents/BlueKeef/src/main/java/ir/rahgozin/wallet/infrastructure/api/resources/CreaditAccountRequestConverter.java:10). در نتیجه requestId واریز فعلاً null است. DB constraint nullable، deduplication کامل نیست.

قرارداد idempotency مناسب باید مشخص کند:

1. کلید را caller می‌فرستد یا سرور؛ برای retry همان عملیات باید همان کلید استفاده شود.
2. کلید در چه محدوده‌ای یکتا است: مشتری/حساب/نوع عملیات یا کل سیستم.
3. درخواست تکراری با payload یکسان، همان نتیجه قبلی را می‌گیرد.
4. همان کلید با مبلغ/حساب متفاوت، conflict می‌گیرد.
5. race دو درخواست همزمان با constraint DB و واحد کاری اتمیک حل می‌شود.
6. درخواست timeoutشده‌ای که در DB commit شده، با retry دوباره پول جابه‌جا نمی‌کند.

حتی بعد از اصلاح persist، فقط unique exception را به HTTP 500 تبدیل‌کردن، رفتار idempotent قابل استفاده‌ای نمی‌سازد. افزودن `existsByRequestId` قبل از insert هم به‌تنهایی کافی نیست؛ دو درخواست می‌توانند همزمان از check عبور کنند.

## ۶. مرز تراکنش و مفهوم دقیق `@Transactional`

در پروژه create، credit و debit در سرویس کیف پول `@Transactional` دارند. پیش‌فرض‌ها: propagation برابر REQUIRED، isolation برابر DEFAULT دیتابیس، readOnly=false؛ RuntimeException و Error به‌صورت پیش‌فرض rollback می‌کنند، checked exception چنین تضمینی ندارد. context تراکنش imperative به thread جدید منتقل نمی‌شود. این موارد برای نسخه Spring Framework 6.1 در [Javadoc رسمی Transactional](https://docs.spring.io/spring-framework/docs/6.1.12/javadoc-api/org/springframework/transaction/annotation/Transactional.html) آمده‌اند.

متدهای CRUD ارث‌رسیده repository مانند save/findAll مرز تراکنش خود را دارند؛ custom queryها الزاماً همان annotation را ندارند. اگر service تراکنش فعال داشته باشد repository در آن مشارکت می‌کند. بنابراین محل تعریف واحد کاری، service است؛ «چند save جداگانه» الزاماً یک عملیات اتمیک نیست. [مستند Spring Data JPA](https://docs.spring.io/spring-data/jpa/reference/jpa/transactions.html).

برای این پروژه:

| عملیات | وضعیت | مرز پیشنهادی |
|---|---|---|
| ساخت حساب | ذخیرهٔ مشتری جدید و حساب در transaction سرویس است. | resolve/create مشتری با حفظ همین مرز و constraint مناسب. |
| واریز/برداشت | service transaction دارد، اما persist فرزند و invariant ناقص‌اند. | اعتبارسنجی دامنه، ثبت مالی، idempotency و outbox در یک transaction. |
| موجودی | service بدون transaction، وابسته به رفتار loading | query/projection کوتاه با readOnly و query محدود. |
| KYC | read و save بدون transaction سرویس | واحد کاری واحد با concurrency/version و اعتبار event. |
| notification | thread دیگر و save مستقل | outbox داخل تراکنش عملیات، ارسال جداگانه با retry. |

`save(account)` لزوماً همان لحظه همه SQLها را flush/commit نمی‌کند؛ موفق‌بودن return آن به معنی موفقیت قطعی commit بعدی نیست. پیام موفقیت و HTTP response باید با همین تفاوت طراحی شوند.

## ۷. اعلان‌ها: وضعیت واقعی و سناریوهای خرابی — P1

[NotificationService:14](/home/jeffry/Documents/BlueKeef/src/main/java/ir/rahgozin/wallet/application/common/NotificationService.java:14) یک `CompletableFuture.runAsync` می‌سازد، Message را با status=PENDING ذخیره می‌کند و Future را نگه نمی‌دارد. هیچ SMS provider، scheduler ارسال یا تبدیل وضعیت به SENT/FAILED در سورس وجود ندارد.

`runAsync` بدون executor از common pool استفاده می‌کند؛ exception داخل task در Future قابل مشاهده است، ولی این کد نتیجه را مشاهده نمی‌کند. [مستند Java 21 CompletableFuture](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/CompletableFuture.html). عبارت `throws RuntimeException` روی متد send خطای thread پس‌زمینه را به caller منتقل نمی‌کند.

سناریوهای واقعی طراحی:

| سناریو | پیامد |
|---|---|
| task پیام commit شود، سپس تراکنش مالی rollback شود. | رکورد «عملیات موفق» برای عملیات ناموفق باقی می‌ماند. |
| عملیات مالی commit شود، ذخیره پیام در task خطا بدهد. | عملیات موفق بدون اعلان ثبت‌شده؛ caller هم از خطا مطلع نمی‌شود. |
| process بعد از commit مالی و پیش از اجرای task متوقف شود. | task در حافظه از دست می‌رود. |
| بار زیاد، query کند یا pool اتصال پر شود. | taskهای blocking DB از common pool اشتراکی استفاده می‌کنند؛ ظرفیت و backpressure مشخص نیست. |
| همان عملیات دوباره اجرا شود. | Message reference/dedup key ندارد و می‌تواند دوباره ساخته شود. |

راه‌حل پیشنهادی: outbox پایدار در همان DB transaction عملیات مالی؛ worker با batch محدود، timeout، retry/backoff و وضعیت پایدار. هر پیام reference به عملیات و کلید dedup داشته باشد. listener بعد از commit، مشکل «اعلان برای rollback» را کاهش می‌دهد، اما به‌تنهایی gap بین commit و crash را حل نمی‌کند. برای تحویل بیرونی نیز idempotency یا پذیرش کنترل‌شده احتمال تکرار لازم است.

## ۸. KYC: چرا فعلاً کار نمی‌کند و بعد از فعال‌سازی چه می‌شود — P1

در [CustomerVerificationService:9](/home/jeffry/Documents/BlueKeef/src/main/java/ir/rahgozin/wallet/application/customer/kyc/CustomerVerificationService.java:9)، `customerRepository` فقط private field است؛ constructor injection، `@Autowired` یا setter configuration ندارد. در [CustomerVerificationListener:14](/home/jeffry/Documents/BlueKeef/src/main/java/ir/rahgozin/wallet/infrastructure/kafka/CustomerVerificationListener.java:14)، `customerVerificationService` هم همین مشکل را دارد. `@Service/@Component` به‌تنهایی این fieldها را inject نمی‌کنند. import استفاده‌نشده `Autowired/RequiredArgsConstructor` هم اثر runtime ندارد.

خود `@KafkaListener` در خط ۱۶ کامنت شده است، پس در وضعیت فعلی پیام Kafka مصرف نمی‌شود. فعال‌کردن annotation بدون رفع موارد زیر کافی نیست:

| نقطه | نقص | نتیجه/اصلاح |
|---|---|---|
| تزریق dependency | هر دو dependency null | اولین مسیر معتبر هنگام استفاده NPE می‌دهد؛ constructor injection با field نهایی. |
| `case "ID"` | `break/return` ندارد | بعد از handleByCustomerId وارد NATIONAL_CODE هم می‌شود. پس از رفع DI، یک event می‌تواند روی مسیر اشتباه اجرا شود. switch arrow یا return صریح. |
| `catch(Exception)` | فقط log می‌کند و عادی برمی‌گردد. | container در آینده exception پردازش را نمی‌بیند؛ retry/DLT نمی‌تواند براساس آن فعال شود. سیاست مشخص برای خطای transient و invalid event لازم است. |
| `findByNationalCode` | نتیجه nullable و بدون check | مشتری ناموجود NPE می‌دهد. |
| کد ملی | در DB یکتا نیست. | query با return تک‌موجودیتی ممکن است چند نتیجه پیدا کند. |
| `Long.valueOf(customerId)` | parse بدون اعتبارسنجی | ID نامعتبر exception می‌دهد؛ event نامعتبر باید از خطای زیرساختی جدا شود. |
| `isEmpty` | whitespace را نمی‌گیرد. | نوع/مقدار شامل فاصله می‌تواند no-op یا parse error شود. |
| identifierType ناشناخته | default ندارد. | event بی‌صدا نادیده گرفته می‌شود. |
| `verified: boolean` | null/عدم وجود را از false جدا نمی‌کند. | اگر binding JSON با همین DTO انجام شود، missing field ممکن است revoke تلقی شود؛ schema باید required بودن را enforce کند. |
| ترتیب event | timestamp/version/eventId ندارد. | event قدیمی یا تکراری می‌تواند وضعیت جدیدتر را بازنویسی کند. |
| lifecycle مشتری | isDeleted بررسی نمی‌شود. | event روی مشتری غیرفعال هم می‌تواند وضعیت را عوض کند. |

نمونه fall-through: event با `identifierType=ID` و value=`123` ابتدا مشتری با id=123 را update می‌کند؛ سپس مشتری با nationalCode=`123` را جست‌وجو می‌کند. اگر وجود نداشته باشد، خطا بعد از اثر اول رخ می‌دهد؛ اگر وجود داشته باشد، ممکن است مشتری دیگری هم تغییر کند. چون تراکنش service مشترک وجود ندارد و exception در listener بلعیده می‌شود، atomicity این دو اثر وجود ندارد.

برای KYC قابل اتکا، schema نسخه‌دار، شناسه event، کلید partition متناسب با مشتری، سیاست ترتیب/نسخه، audit منبع تصمیم، idempotency پردازش و observability لازم است. صرف ترتیب Kafka در یک partition، مانع تصمیم قدیمی از producerهای مختلف یا replay بدون نسخه نمی‌شود.

## ۹. مجوز و invariantهای دامنه

در متدهای WalletService هیچ subject/caller، ownership check یا سیاست دسترسی وجود ندارد. دریافت شماره حساب یا customerId از HTTP اثبات مالکیت نیست. نبود dependency امنیتی و کنترل دسترسی در لایه API هم باید همزمان بررسی شود. اعمال authentication در gateway به‌تنهایی جای کنترل مالکیت در سرویس را نمی‌گیرد.

`isVerified` و `isDeleted` به عملیات حساب متصل نیستند. اینکه برای واریز، برداشت یا inquiry کدام وضعیت مجاز است باید تصمیم کسب‌وکار صریح باشد. فعلاً وجود فیلد به معنی enforce شدن سیاست نیست.

حداقل invariantهای موردنیاز برای تعریف رفتار:

- حساب وجود داشته باشد و متعلق به subject مجاز باشد.
- حساب/مشتری برای عملیات فعال باشد و وضعیت KYC لازم را داشته باشد.
- مبلغ معتبر، مثبت، در واحد مشخص و زیر سقف عملیات باشد.
- برداشت نتواند موجودی قابل برداشت را زیر حد مجاز ببرد.
- درخواست تکراری فقط یک اثر مالی داشته باشد.
- ثبت مالی و پیام قابل ارسال با وضعیت نهایی عملیات سازگار باشند.
- تغییر مبلغ/جهت رکورد ثبت‌شده بدون ردپای جبرانی مجاز نباشد.

این‌ها توصیه طراحی‌اند؛ قانون کسب‌وکار خاصی مانند «هر مشتری دقیقاً یک حساب» یا «سقف قانونی مشخص» از سورس قابل استنتاج نیست و در گزارش فرض نشده است.

## ۱۰. ارزیابی آزمون‌های موجود و نتایج واقعی

اجرای `./mvnw test` در این بررسی ۵ تست را اجرا کرد: ۴ failure، صفر error و صفر skipped. build تست ناموفق است. گزارش‌ها: [WalletServiceTest.txt](/home/jeffry/Documents/BlueKeef/target/surefire-reports/ir.rahgozin.wallet.application.wallet.WalletServiceTest.txt) و [WalletControllerTest.txt](/home/jeffry/Documents/BlueKeef/target/surefire-reports/ir.rahgozin.wallet.infrastructure.api.WalletControllerTest.txt).

| آزمون | نتیجه مشاهده‌شده | ارزش و محدودیت |
|---|---|---|
| موجودی در WalletServiceTest | expected=50000، actual=150000 | نقص sign/direction را نشان می‌دهد. نام تست از limit روزانه و بدون تراکنش صحبت می‌کند، ولی fixture پانزده تراکنش دارد و limit را تست نمی‌کند. |
| فهرست تراکنش‌ها | expected=75000، actual=0 | TODO سرویس را آشکار می‌کند؛ انتظار تست با query تنظیم‌شده سازگار نیست. |
| rateLimitResetsForDifferentCustomer | ششمین درخواست expected=429، actual=200 | off-by-one واقعی `counter > limitation` را نشان می‌دهد. |
| testRateLimit | expected=200، actual=429 | counter static و عدم پاک‌سازی state باعث نشت بین تست‌ها شده است. |
| testRateLimitUnderConcurrentRequests | pass | pass اثبات ایمنی همزمانی نیست؛ assertion و شمارنده تست ضعیف‌اند. |

جزئیات آزمون service: [WalletServiceTest:28](/home/jeffry/Documents/BlueKeef/src/test/java/ir/rahgozin/wallet/application/wallet/WalletServiceTest.java:28) تنها WalletService را در context قرار می‌دهد؛ repository و notification mock هستند. بنابراین cascade، persist، SQL، commit، DI سرویس KYC و ارسال async اصلاً بررسی نمی‌شوند. fixtureها Set را پیش از وصل‌کردن به Account پر می‌کنند؛ به همین دلیل recursion افزودن بعدی به graph موجود را نیز نمی‌بینند.

در تست transaction list، query برابر `direction=deposit` و `fromAmount=6000` است. پنج deposit ده‌هزار و پنج withdrawal پنج‌هزار ساخته شده است. اگر معنای طبیعی فیلتر رعایت شود، خروجی باید پنج deposit با مجموع ۵۰٬۰۰۰ باشد؛ انتظار ۷۵٬۰۰۰ همه ده تراکنش را جمع کرده است. قرارداد query باید روشن شود، سپس assertion بازنویسی شود. صرفاً عوض‌کردن پیاده‌سازی برای پاس‌کردن ۷۵٬۰۰۰ ممکن است فیلتر را عمداً خراب کند. [WalletServiceTest:100](/home/jeffry/Documents/BlueKeef/src/test/java/ir/rahgozin/wallet/application/wallet/WalletServiceTest.java:100).

جزئیات آزمون concurrent در [WalletControllerTest:82](/home/jeffry/Documents/BlueKeef/src/test/java/ir/rahgozin/wallet/infrastructure/api/WalletControllerTest.java:82):

- `okResultCount[0]++` خودش اتمیک نیست و می‌تواند موفقیت‌ها را کمتر بشمارد.
- فقط `<=5` بررسی می‌شود؛ صفر موفقیت هم pass می‌شود، حتی اگر همه درخواست‌ها خطای سرور بدهند.
- exception داخل task فقط چاپ می‌شود و تست را fail نمی‌کند.
- Futureهای submit نگه داشته نشده‌اند؛ شکست taskها از طریق get بررسی نمی‌شود.
- نتیجه `awaitTermination` فقط log شده است؛ تمام‌نشدن taskها شکست تست نیست.
- `assert` زبان Java به فعال بودن assertions وابسته است؛ در اجرای فعلی Surefire فعال بوده، اما JUnit assertion صریح و مستقل از runtime flag مناسب‌تر است.
- state static از تست قبلی پاک نمی‌شود؛ درخواست‌های از پیش مسدودشده می‌توانند همین تست را ظاهراً موفق کنند.
- MockMvc اینجا correctness مسیر HTTP+DB واقعی را تأیید نمی‌کند؛ WalletService mock است و پوشش context path deployment نیز باید جداگانه بررسی شود.

RandomStringUtils برای شناسه fixture استفاده شده است. احتمال برخورد یا customerId برابر وجود دارد و تشخیص شکست را سخت می‌کند؛ fixtureهای deterministic با id مشخص بهترند.

## ۱۱. مجموعه آزمون‌های ضروری بعد از اصلاح

| سطح | سناریوهای معنی‌دار |
|---|---|
| Unit دامنه | مثبت/صفر/منفی/null بودن مبلغ؛ جمع دقیق؛ direction نامعتبر؛ KYC/deleted policy؛ شناسه حساب صحیح؛ خطای not found. |
| Mapping/JPA integration | ساخت مشتری+حساب؛ persist واقعی تراکنش و سپس clear/reload؛ constraintها؛ عدم recursion؛ enum persistence؛ rollback کامل. |
| HTTP contract | create، credit، debit، balance و transactions با JSON/params درست؛ serialization DTO؛ وضعیت‌های 400/404/409/429؛ authentication/ownership؛ context path واقعی. |
| Idempotency | retry ترتیبی، retry همزمان، payload متفاوت با همان کلید، timeout پس از commit؛ assert دقیق تعداد رکورد و موجودی. |
| Concurrency مالی | دو برداشت همزمان که فقط یکی باید مجاز باشد؛ barrier برای همزمان‌سازی؛ assert وضعیت تک‌تک پاسخ‌ها و موجودی نهایی. |
| Notification/outbox | rollback مالی بدون پیام؛ commit با پیام؛ crash/retry worker؛ ارسال تکراری؛ FAILED و بازیابی. |
| KYC/Kafka | هر دو identifierType، نوع ناشناخته، مشتری ناموجود، dependency injection، replay، event قدیمی، failure و retry/DLT. |
| کارایی query | query count محدود، عدم findAll کل داده، pagination پایدار و داده حجیم نماینده بار واقعی. |

برای اطمینان از رفتار SQL/locking و Kafka، تست با همان DB/زیرساخت هدف لازم است؛ H2 و mock همۀ اختلاف‌های runtime را نشان نمی‌دهند. dependencyهای Testcontainers در pom فعلی کامنت هستند. افزودن ابزار فقط وقتی ارزش دارد که سناریوی failure و assert واقعی تعریف شده باشد.

## ۱۲. ترتیب پیشنهادی اصلاح

1. قرارداد شناسه‌ها، مبلغ، direction و پاسخ‌ها را نهایی کنید؛ converter برداشت و serialization واریز را درست کنید.
2. persistence مشتری/حساب/تراکنش و equality entityها را درست کنید؛ با integration test و reload اثبات کنید.
3. balance و query تاریخچه را با فیلتر، pagination و مبلغ دقیق پیاده کنید.
4. ownership، وضعیت KYC/deleted، constraintها و invariant برداشت را enforce کنید.
5. idempotency و همزمانی را با constraint/lock و آزمون رقابتی پوشش دهید.
6. notification را به outbox پایدار با worker قابل مشاهده تبدیل کنید.
7. DI، switch، خطاها و schema KYC را اصلاح کنید؛ بعد listener و سیاست commit/retry را فعال کنید.
8. تست‌های موجود را از نظر انتظار و isolation درست و سناریوهای integration را اضافه کنید.

این ترتیب مانع از آن می‌شود که با رفع یک مانع ظاهری، endpoint به عملیات مالی نادرست اما ظاهراً موفق تبدیل شود.
