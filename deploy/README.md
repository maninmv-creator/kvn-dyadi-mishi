# Админка приложения на отдельном VPS

Домен: https://app.unclemisha.ru. Это редактор приложения и сервер его обновлений. Он обращается к GitHub Actions для сборки Android/Windows. Панель STEALTHNET, её база и VPN-узлы сюда не переносятся.

На сервере код размещён в /opt/kvn-app/source, а .env с паролями и токенами — уровнем выше: /opt/kvn-app/.env. В GitHub секретов нет.

Из /opt/kvn-app:

```sh
docker compose --env-file .env -f source/deploy/compose.yml ps
docker compose --env-file .env -f source/deploy/compose.yml logs --tail=50 editor
docker compose --env-file .env -f source/deploy/compose.yml up -d --build
```

Окружение: ADMIN_PASSWORD, SESSION_SECRET, DEPLOY_TOKEN, GITHUB_REPO, GITHUB_TOKEN. Токен GitHub должен иметь Actions read/write для одного репозитория приложения. Он не нужен для обычного входа пользователей в кабинет.

Caddy автоматически получает и продлевает TLS-сертификат. Наружу открыты HTTP/HTTPS; Node.js доступен только во внутренней сети Docker.

Постоянные данные: volumes kvn-app_editor-data, kvn-app_caddy-data, kvn-app_caddy-config. Не удаляйте их при обновлении приложения. Ключ подписи Android хранится отдельно в /opt/kvn-app/private и нужен для всех последующих обновлений.

GitHub repository variables: CONFIG_URL=https://app.unclemisha.ru/v1/config, EDITOR_URL=https://app.unclemisha.ru, APP_NAME=КВН от дяди Миши.

GitHub Actions Secrets: KEYSTORE_BASE64, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD, DEPLOY_TOKEN. Эти значения нельзя добавлять в исходные файлы.
