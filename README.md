# OBS NBU Adapter

Адаптер до відкритих даних Національного банку України. Отримує офіційні курси, реєстр банків і всі довідники НБУ, перевіряє їх і віддає в одному форматі через mTLS gRPC. Нічого не зберігає: історію, розклад оновлення та споживачів має [obs-reference-data-service](../obs-reference-data-service/README.md).

Java 25, Spring Boot 4.0.11, Spring gRPC. [Контракт](api/src/main/proto/obs/nbu/v1/nbu_data.proto):

| RPC | Джерело на bank.gov.ua |
| --- | --- |
| `GetOfficialRates(date)` | `/NBUStatService/v1/statdirectory/exchange`. Порожня відповідь: курс на цей день ще не опубліковано |
| `ListDirectories` | `/NBUStatService/v1/statdirectory/stat/dim`, а також `banks` і `bank_branches` |
| `GetDirectory(code)` | `/stat/dim/{code}`, для банків — `/NBU_BankInfo/get_data_branch` і `get_data_branch_glbank` |

Правила:

- Код запису — поле, за яким названо довідник: `R040` для `kl_r040`. Якщо воно не унікальне, ключем стає комбінація всіх кодових полів через `:`; поля ключа вказано в `key_fields`. Рядки без жодного коду пропускаються.
- `ACTIVE=true` мають лише банки з переліку чинних. Банки в ліквідації лишаються в довіднику.
- Курс приймається, лише якщо дата у відповіді збігається із запитаною, значення додатні й без повторів. Підозрілі дані відхиляються цілком: `FAILED_PRECONDITION`.
- Збої мережі, 429 і 5xx повторюються до трьох разів, далі `UNAVAILABLE`. Відповідь понад 20 МБ відхиляється.

## Виняток TLS

Сервер `bank.gov.ua` підтримує лише TLS 1.2, а [політика OBS](../obs-tls/README.md) дозволяє тільки TLS 1.3 з `X25519MLKEM768`. Тому цей сервіс викликає `HybridTls.requireExceptOutboundTls12()`. TLS 1.2 вмикає один HTTP-клієнт, лише з ECDHE та AES-GCM і з повною перевіркою сертифіката та імені сервера. gRPC-сервер працює за загальною політикою. Запити не містять даних OBS. Коли НБУ ввімкне TLS 1.3, виняток треба прибрати.

## Запуск

Потрібні `NBU_TLS_CERTIFICATE`, `NBU_TLS_PRIVATE_KEY`, `NBU_TLS_CA` і `NBU_READERS` — SPIFFE URI сервісу довідників. Порти: gRPC `9101`, health `8101`. Мережева політика має дозволяти вихід лише до `bank.gov.ua:443`.

```bash
./scripts/verify.sh
```

Тести замінюють НБУ локальним HTTP-сервером з його форматами відповідей.
