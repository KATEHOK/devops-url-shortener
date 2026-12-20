# devops-url-shortener

Учебный проект по курсу "Основы технологического конвейера разработки ПО". Приложение - сервис коротких ссылок, HTTP-версия моего [java-url-shortener](https://github.com/KATEHOK/java-url-shortener): ядро то же, консоль заменена на HTTP API, настройки берутся из переменных окружения.

## CI/CD

Workflow - `.github/workflows/ci-cd.yml`, одна джоба `build` на `ubuntu-latest`. Запускается на push в любую ветку, на pull request в `main` и вручную (Run workflow во вкладке Actions).

| Шаг | Что делает |
|---|---|
| `actions/checkout@v7` | забирает код коммита |
| `actions/setup-java@v6` | ставит JDK 25 (Temurin) и восстанавливает кэш Maven |
| Resolve dependencies | `./mvnw -B dependency:resolve dependency:resolve-plugins` - скачивает зависимости и плагины, которых нет в кэше |
| Lint | `./mvnw -B spotless:check` - проверка форматирования |
| Build and test | `./mvnw -B verify` - компиляция, тесты, сборка jar |
| Upload jar | `actions/upload-artifact@v7` - jar как артефакт `url-shortener-jar` |
| Upload test reports | `actions/upload-artifact@v7` - отчеты тестов, даже если тесты упали |

Кэш. `setup-java` с `cache: maven` хранит `~/.m2/repository` и скачанный wrapper-ом Maven. Ключ считается по `pom.xml` и `maven-wrapper.properties`, так что пока зависимости не менялись, повторный запуск берет все из кэша и ничего не скачивает.

Артефакты - внизу страницы запуска, в блоке Artifacts: `url-shortener-jar` (хранится 14 дней) и `test-reports`. Jar после распаковки запускается `java -jar url-shortener.jar`.

`GITHUB_TOKEN` в джобе только на чтение (`permissions: contents: read`), секреты не нужны.

## Сборка и запуск

Нужна только JDK 25, Maven ставить не надо - есть Maven Wrapper. На Windows вместо `./mvnw` - `mvnw.cmd`.

```bash
./mvnw verify
java -jar target/url-shortener.jar
curl localhost:8080/health
```

Логи идут в stdout, ссылки хранятся в `data/` и переживают перезапуск.

## Настройки

| Переменная | По умолчанию | Что задает |
|---|---|---|
| `PORT` | `8080` | порт HTTP |
| `BASE_URL` | - | начало короткой ссылки, без нее берется `http://` + заголовок `Host` |
| `DATA_DIR` | `data` | каталог с данными |
| `LINK_TTL` | `P1D` | время жизни ссылки |
| `LINK_LIMIT_DEFAULT`, `LINK_LIMIT_MAX` | `10`, `1000` | лимит переходов по умолчанию и максимум |

Остальные (`URL_MAX_LENGTH`, `CODE_LENGTH`, `CODE_ATTEMPTS`, `CLEANUP_PERIOD`) и допустимые значения - в `Config.java`.

## API

| Запрос | Ответ |
|---|---|
| `GET /health` | `200 {"status":"UP"}` |
| `POST /api/v1/links` с `{"url": "...", "limit": 5}` | `201`, ссылка и UUID владельца (поле `owner` и заголовок `X-User-Id`) |
| `GET /{code}` | `302` на исходный URL |
| `GET /api/v1/links` | мои ссылки, нужен заголовок `X-User-Id` |
| `PATCH`, `DELETE /api/v1/links/{code}` | поменять `url`/`limit` или удалить, только владелец |
| `GET /api/v1/notices` | мои уведомления (лимит исчерпан, ссылка протухла) |

Ошибки приходят как `{"error": "..."}` с кодом 4xx/5xx.
