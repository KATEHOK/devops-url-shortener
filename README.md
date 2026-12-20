# devops-url-shortener

Учебный проект по курсу "Основы технологического конвейера разработки ПО". Приложение - сервис коротких ссылок, HTTP-версия моего [java-url-shortener](https://github.com/KATEHOK/java-url-shortener): ядро то же, консоль заменена на HTTP API, настройки берутся из переменных окружения.

## CI/CD

Workflow - `.github/workflows/ci-cd.yml`, три джобы на `ubuntu-latest`: `build`, `image` и `smoke`. Запускается на push в любую ветку, на push тега `v*.*.*`, на pull request в `main` и вручную (Run workflow во вкладке Actions).

Джоба `build`:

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

Джоба `image` запускается после `build`, собирает Docker-образ из `Dockerfile` и публикует его в GitHub Container Registry (GHCR). Теги считает `docker/metadata-action`, а сборку, теги и push делает один шаг `docker/build-push-action`:

- push в `main` и ручной запуск из `main` - `sha-<7 символов коммита>` и `latest`;
- push тега `v1.2.3` - `1.2.3`, `1.2` и `sha-<коммит>`;
- другие ветки и pull request - образ только собирается, в GHCR не попадает.

Джоба `smoke` после публикации скачивает образ по digest из этого же запуска, запускает контейнер с лимитом памяти 256 МБ и проверяет `/health` и создание ссылки.

`GITHUB_TOKEN` в `build` только на чтение (`permissions: contents: read`), у `image` дополнительно `packages: write` для push в GHCR. Своих секретов нет.

## Сборка и запуск

Нужна только JDK 25, Maven ставить не надо - есть Maven Wrapper. На Windows вместо `./mvnw` - `mvnw.cmd`.

```bash
./mvnw verify
java -jar target/url-shortener.jar
curl localhost:8080/health
```

Логи идут в stdout, ссылки хранятся в `data/` и переживают перезапуск.

## Docker

Образ собирается в два этапа: на `eclipse-temurin:25-jdk-alpine` Maven Wrapper собирает jar, в финальный образ на `eclipse-temurin:25-jre-alpine` попадает только jar. Приложение работает от пользователя `app` (uid 10001), данные пишет в `/app/data`.

```bash
docker pull ghcr.io/katehok/devops-url-shortener:latest
docker run -d --name shortener -p 8080:8080 ghcr.io/katehok/devops-url-shortener:latest
curl localhost:8080/health
curl -i -X POST localhost:8080/api/v1/links -d '{"url":"https://example.com"}'
```

Вместо `latest` можно взять версию (`1.0.0`) или тег коммита (`sha-...`) со страницы пакета. Чтобы ссылки переживали пересоздание контейнера, нужен том: `-v shortener-data:/app/data`. Локальная сборка - `docker build -t url-shortener .`.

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
