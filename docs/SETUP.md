# Настройка GitHub и сборки

## Что уже готово в Termux

- `git 2.56.1`
- `gh 2.106.1` (GitHub CLI)

## Шаг 1. Вход в GitHub (делаешь ты, один раз)

```bash
gh auth login
```

Отвечай так:

- **GitHub.com**
- **HTTPS**
- **Login with a web browser**
- скопируй код, открой ссылку, введи код, подтверди

Токен останется в Termux. В чат его присылать не нужно, я его не увижу.

Проверка:

```bash
gh auth status
```

## Шаг 2. Форк (после логина могу сделать я)

Рекомендую **публичный форк** exteraless: у публичных репозиториев Actions бесплатные и
без лимита минут, а сборка Telegram тяжёлая (первый прогон 30–60 минут).

```bash
gh repo fork exteraless/exteraless --clone=false --remote=false
gh repo rename litegram
```

Если нужен приватный репозиторий — тогда не форк, а пустой репо и push всей истории:

```bash
gh repo create litegram --private --source=. --remote=origin --push
```

Приватным дают 2000 минут Actions в месяц — на 2–3 полные сборки.

## Шаг 3. Секреты репозитория

Нужны два обязательных и несколько необязательных.

### 3.1. `TELEGRAM_APP_ID` и `TELEGRAM_APP_HASH`

1. Зайди на <https://my.telegram.org> под своим номером.
2. **API development tools** → создать приложение.
3. Запиши `api_id` и `api_hash`.

Это не «секрет аккаунта», но и в публичный код их класть нельзя. Они попадут только
в GitHub Secrets.

### 3.2. `LOCAL_PROPERTIES`

Файл `local.properties` в корне, закодированный в base64:

```properties
TELEGRAM_APP_ID=123456
TELEGRAM_APP_HASH=0123456789abcdef0123456789abcdef
# необязательно:
# MAPS_API_KEY=...
# GLYPH_API_KEY=...
```

```bash
base64 -w0 local.properties | gh secret set LOCAL_PROPERTIES --repo <user>/litegram
```

### 3.3. `RELEASE_KEYSTORE`

Ключ подписи. **Потеряешь — обновления поверх установленного приложения выпустить нельзя.**
Сгенерировать можно так (я могу сделать это за тебя):

```bash
keytool -genkeypair -v \
  -keystore TMessagesProj/release.keystore \
  -alias litegram -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass <pass> -keypass <pass> \
  -dname "CN=Litegram, O=Litegram, C=US"

base64 -w0 TMessagesProj/release.keystore | gh secret set RELEASE_KEYSTORE --repo <user>/litegram
```

Пароли `KEYSTORE_PASS`, `ALIAS_NAME`, `ALIAS_PASS` тоже добавляются в `local.properties`
(они уходят в `LOCAL_PROPERTIES`), иначе CI подпишет отладочным ключом.

### 3.4. Необязательные

- `TG_BOT_TOKEN`, `TG_API_ID`, `TG_API_HASH`, `TG_CHAT_ID` — автопостинг APK в канал.
  Если не заданы, шаг просто пропускается.

## Шаг 4. Первая сборка

```bash
gh workflow enable "Release Build" --repo <user>/litegram
gh workflow run "Release Build" --repo <user>/litegram
gh run watch --repo <user>/litegram
```

APK будет в артефактах прогона (`Release`), плюс workflow сам создаст GitHub pre-release
`ci-<sha>`.

## Что важно знать заранее

- **Пакет.** Сейчас `APP_PACKAGE=com.exteraless.app`. Для своего клиента меняем на
  `app.litegram` (или `com.litegram.app`). Пакет завязан на `google-services.json`
  (Firebase) и на некоторые `provider authority` — при смене пакета нужен свой
  `google-services.json` либо временно отключить google-services/crashlytics.
- **Имя и лого.** По GPL нельзя выдавать форк за exteraGram/exteraless; своё имя и иконка
  обязательны. `litegram` подходит.
- **Сборка на телефоне** возможна (11 ГБ RAM, 58 ГБ диска), но это часы и риск OOM.
  CI — основной путь, телефон — для правок и быстрых проверок.
