# Модели, ключ и квоты

[Документация](README.md) · [Установка](INSTALL-SERVER.md) · [Диагностика](TROUBLESHOOTING.md)

## API владельца сервера

Самый простой способ — [меню `/aicraftapi` в игре](PROVIDERS.md). При выборе этого способа оставьте `api_key_file` пустой строкой. Профиль из игры имеет приоритет над файловой конфигурацией. Веб-поиск в поставке отключён.

### Вариант для терминала

Перед установкой откройте [пример настроек](../deploy/cloud_engineering_config.example.json). Для OpenAI выполните `sudo python3 -I -B installer/set_key.py` из корня проекта и укажите в JSON `"api_key_file": "/etc/aicraft/openai.key"`. Ввод ключа скрыт. Для другого сервиса задайте отдельный файл. Например, для DeepSeek выполните `sudo python3 -I -B installer/set_key.py --provider deepseek` и замените соответствующие поля в примере следующими значениями, сохранив остальные настройки.

```json
{
  "backend": "openai_api",
  "api_base": "https://api.deepseek.com",
  "api_protocol": "chat_completions",
  "api_key_file": "/etc/aicraft/deepseek.key",
  "model": "deepseek-flash",
  "safety_model": "deepseek-flash",
  "chat_format": "json_object",
  "chat_thinking": "thinking_disabled",
  "chat_token_limit": "max_tokens",
  "atlas_mode": "auto"
}
```

`backend` обозначает общий адаптер и остаётся `openai_api`. Протоколы — `responses` и `chat_completions`. Во втором случае `chat_format` принимает `json_object`, `json_schema` или `prompt`. Режимы `chat_thinking` — `omit`, `reasoning_effort`, `thinking_disabled` или `enable_thinking_false`. Лимит ответа передаётся через `max_tokens` либо `max_completion_tokens`. В режиме `atlas_mode=auto` запрос картинки делается только для листа материалов у OpenAI. Явный `images` требует совместимого `/images/generations`, модели `atlas_model` и ответа `b64_json`. Режим `local` для листа означает отрисовку PNG по данным текстовой модели.

Никогда не записывайте сам ключ в JSON, TOML, параметры запуска или чат. В JSON указывается только путь. Для смены ключа запустите соответствующий `set_key.py` ещё раз. При смене провайдера используйте новый файл ключа. Рабочий файл генератора расположен в `/opt/aicraft-engineer/deploy/cloud_engineering_config.json`.

| Параметр | Значение в поставке | Назначение |
| --- | --- | --- |
| `model` | [gpt-6.2-sol](https://developers.openai.com/api/docs/models/gpt-6.2-sol) | Механики, названия и пиксельные иконки |
| `safety_model` | `gpt-6.2-sol` | Проверка заявки и результата в отдельных запросах |
| `atlas_model` | [gpt-image-2.5-flare](https://developers.openai.com/api/docs/models/gpt-image-2.5-flare) | Лист материалов 1536×1024, если его запрашивает мод |
| `reasoning_effort`, `icon_reasoning_effort`, `safety_reasoning_effort` | `medium` | Уровень рассуждения для генерации, иконок и проверки |
| `parallel_players` | 2 | Сколько инженерных заданий можно обрабатывать одновременно, максимум 20 |
| `parallel_per_player` | 1 | Одновременные задания одного игрока, максимум 2 |
| `max_attempts` | 5 | Верхняя граница попыток генерации механики при исправимых ошибках |

При изменении файловой конфигурации после установки согласуйте настройки провайдера, модели и пути с `/opt/aicraft-pool/controller.json`. Поле `OpenAI Text Model` в `/opt/minecraft-survival/config/aicraft-common.toml` должно совпадать с файловым `model`. Сохраните маркер `aicraft-sprite`. Дождитесь окончания работ, перезапустите `aicraft-items`, `aicraft-test-controller`, `aicraft-engineer` и основной сервер. Для переключения через меню правка файлов и перезапуск не нужны.

## Расход конкретного игрока

Таймер `aicraft-usage.timer` примерно раз в минуту обновляет SQLite и данные индикатора. После первого запуска импорта можно запросить статистику. Выполните в Bash команды ниже. Функция действует только в текущем терминале и запускает отчёт с правами службы статистики.

```bash
aicraft_usage() {
  sudo setpriv --reuid=aicraft-usage --regid=aicraft-usage --groups=minecraft-survival \
    /usr/bin/python3 -I -B /opt/aicraft-usage/player_usage.py "$@"
}
aicraft_usage report --days 7
aicraft_usage report --player YourPlayer --days 7 --details
```

Замените `YourPlayer` на ник или UUID игрока. Строка `unattributed` указывает на расход без подтверждённого владельца. `unmeasured` означает, что сведения о токенах не получены. Для расхода складываются вход и выход. Кэшированный ввод и токены рассуждения уже входят в эти числа. Денежная стоимость зависит от тарифа модели, типа токенов и изображений. Сверяйте её с отчётом провайдера.

## Как выставить лимит

Для изменения нужен UUID, известный серверу по белому списку, кэшу пользователей или истории операций. Подставьте его в переменную. Пример назначает игроку 14 млн токенов с текущего момента, сохраняя историю.

```bash
PLAYER_UUID='замените-на-UUID-игрока'
aicraft_usage quota --player "$PLAYER_UUID" --tokens 14000000 --fresh
```

Без `--fresh` сохраняется прежняя точка отсчёта, а при её отсутствии учитываются последние семь суток. `--tokens 0` закрывает новые генерации. Чтобы вернуть ∞, выполните отдельную команду.

```bash
aicraft_usage quota --player "$PLAYER_UUID" --tokens unlimited
```

Квота блокирует новые заявки после обновления остатка. Начатые задания и повторы могут закончиться позже и превысить его. Сбой статистики, пропущенные измерения и задержка обновления также влияют на цифры. Настройте контроль расходов у провайдера до приглашения игроков. Не публикуйте базу `/var/lib/aicraft-usage/players.sqlite3`, файлы учёта, вывод отчётов или заявки с данными игроков.


### Защита очереди от нехватки памяти

В новой примерной конфигурации `memory_admission.enabled=true`: перед началом новой заявки проверяются доступная память Linux, лимит cgroup (если установлен) и PSI. Уже работающие заявки не останавливаются, новые остаются в очереди. Минимальный интервал старта — 15 секунд; после высокого давления требуется 10 секунд стабильных показателей. `parallel_players` и `parallel_per_player` остаются верхними пределами. При обновлении существующей установки блок можно перенести из `deploy/cloud_engineering_config.example.json`; без блока поведение остаётся прежним. Настраивайте резервы под свой VPS, не отключайте защиту только чтобы скрыть нехватку ресурсов.
