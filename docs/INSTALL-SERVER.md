# Установка сервера AICraftBORON2000

[Документация](README.md) · [Модели и квоты](SETTINGS.md) · [Диагностика](TROUBLESHOOTING.md)

Инструкция рассчитана на **новую машину с Ubuntu Server 24.04 x86-64**, systemd, OpenJDK 21, Minecraft Java 1.21.1 и NeoForge 21.1.241. Для первого запуска закладывайте от 8 ГБ ОЗУ и место под сборку, три экземпляра игры и резервные копии. В зависимости от нагрузки может понадобиться больше памяти. Число слотов по умолчанию равно 50 и само по себе не гарантирует производительность при таком онлайне.

Установщик создаёт системных пользователей, ключ выпуска, службы и новые каталоги. Он прерывается при обнаружении существующей установки и не выполняет обновление. Сначала сделайте снимок машины. Используйте доверенную копию исходников, к которой нет доступа на запись у других пользователей. Перед запуском с правами администратора просмотрите содержимое `installer/` и `deploy/`.

## 1. Сборка

Выполняйте команды из корня проекта на той же машине, на которой ставите сервер. Сборку и установщик NeoForge запускайте от обычного пользователя.

```bash
sudo apt update
sudo apt install openjdk-21-jdk-headless ca-certificates-java python3 python3-pil python3-cryptography util-linux
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
java -version
cd aicraft-functional
bash ./gradlew clean build writeDynamicModuleClasspath
cd ..
```

Сохраните каталог `aicraft-functional/build` и кэш Gradle до конца установки. Помимо `aicraft-1.8.0-public.1.jar` нужны скомпилированные классы и список библиотек `dynamic-module-classpath.txt`. Установщик сверит JAR с классами и сделает отдельные копии библиотек для генератора и для контроля сборок.

## 2. Чистая установка NeoForge

Загрузите установщик версии **21.1.241** с [сайта NeoForge](https://neoforged.net/) и поместите его в домашний каталог. Создайте пустой каталог, куда установщик NeoForge скачает библиотеки сервера.

```bash
mkdir "$HOME/neoforge-clean"
(
  cd "$HOME/neoforge-clean" &&
  java -jar "$HOME/neoforge-21.1.241-installer.jar" --installServer
)
```

Прочитайте [лицензионное соглашение Minecraft](https://www.minecraft.net/eula). Если принимаете его, создайте `$HOME/neoforge-clean/eula.txt` со строкой `eula=true`. Без этого шага установка остановится. Переносится только решение о принятии условий, библиотеки сервера и файл аргументов запуска. Не используйте каталог существующего сервера.

## 3. Модель и ключ API

Генератор, служба предметов и независимый проверяющий процесс обращаются к OpenAI API. Убедитесь, что у вашего проекта есть доступ к выбранной модели и настроена оплата. Генерация, проверки и повторы могут расходовать средства. Задайте подходящие оповещения о расходах перед доступом игроков. Текст заявок, описание предметов, исходники механик и результаты испытаний могут передаваться провайдеру. Предупредите об этом игроков.

Перед установкой сверьте `model` и `safety_model` в `deploy/cloud_engineering_config.example.json` с доступными вашему проекту моделями. По умолчанию указана `gpt-6.2-sol`. При смене основной модели поправьте также `OpenAI Text Model` в `installer/aicraft-common.toml`. Маркер `aicraft-sprite` используется внутри службы иконок. Адреса локальных служб и пути к токенам оставьте как есть.

```bash
sudo python3 -I -B installer/set_key.py
sudo python3 -I -B installer/install.py \
  --neoforge-dir "$HOME/neoforge-clean" \
  --jar aicraft-functional/build/libs/aicraft-1.8.0-public.1.jar
```

Первый скрипт запросит ключ со скрытым вводом. Он хранится в `/etc/aicraft/openai.key` вне репозитория. Администратор и процессы под учётной записью `aicraft-engineer` могут его прочитать. Для игры создаётся отдельный токен локальной службы предметов. Клиенту игрока ключ API не нужен. При завершении установки службы ещё остановлены.

## 4. Первый запуск

```bash
sudo systemctl enable --now aicraft-items.service aicraft-usage.timer \
  aicraft-node@a.service aicraft-node@b.service aicraft-test-controller.service \
  minecraft-survival.service aicraft-engineer.service

sudo systemctl is-active aicraft-items.service aicraft-usage.timer \
  aicraft-node@a.service aicraft-node@b.service aicraft-test-controller.service \
  minecraft-survival.service aicraft-engineer.service
sudo journalctl -b -u minecraft-survival -u aicraft-test-controller \
  -u aicraft-engineer -u aicraft-items -n 100 --no-pager
```

Дождитесь строки `Done` основного сервера. Для каждого испытательного узла проверьте наличие `server_pid` и увеличивающееся значение `tick` в двух последовательных выводах.

```bash
for sample in 1 2
do
  for node in a b
  do
    printf '\nУзел %s, замер %s\n' "$node" "$sample"
    sudo systemctl show "aicraft-node@$node.service" -p MainPID
    sudo cat "/var/lib/aicraft-nodes/$node/root/opt/minecraft-survival/fixture-server-ready.json"
  done
  if [ "$sample" = 1 ]; then sleep 2; fi
done
```

Для игроков откройте только игровой порт TCP 25565. Порты 18085 и 18086 служат для локального обмена. Включены проверка аккаунтов и белый список, RCON выключен. Для добавления игрока замените `YourPlayer` на точный ник. Команда действует, пока работает основной сервер.

```bash
printf '%s\n' 'whitelist add YourPlayer' | sudo -u minecraft-survival timeout 3 tee /opt/minecraft-survival/console.fifo >/dev/null
sudo journalctl -u minecraft-survival -n 15 --no-pager
```

Сообщите игрокам адрес и передайте им тот же `aicraft-1.8.0-public.1.jar` из `aicraft-functional/build/libs`. Следуйте [инструкции для клиента](CLIENT.md). Для инженерного стола игрок должен явно доверить серверу загрузку Java-модулей через аргумент `-Daicraft.trustedModuleServers`. Сначала проверьте выдачу названия и иконки, затем одну простую заявку на инженерном столе. Дождитесь публикации, проверьте поведение в игре и отображение предмета на клиенте. После первого расхода сверьте [отчёт и лимиты игроков](SETTINGS.md).

## Что запущено

| Компонент | Назначение |
| --- | --- |
| `minecraft-survival` | Основной мир под `/opt/minecraft-survival`. Запускается с параметром `-Daicraft.releaseKeys=/var/lib/aicraft-approvals` для проверки подписей. |
| `aicraft-items` | Локальная генерация названий и изображений через порт 18085. |
| `aicraft-engineer` | Обработка заявок, подготовка исходников и сборка модулей. Рабочий каталог `/opt/aicraft-engineer`. |
| `aicraft-test-controller` | Сверка сборки, независимая проверка и запуск испытаний через порт 18086. Закрытый ключ выпуска `/var/lib/aicraft-pool/release.key` доступен только администратору и контроллеру. |
| `aicraft-node@a` и `aicraft-node@b` | Два изолированных сервера с виртуальными игроками. Для каждого заданы лимит памяти 1280 МБ и временная файловая система 256 МБ. Мир узла очищается при его перезапуске. |
| `aicraft-usage.timer` | Периодическое обновление статистики и данных индикатора. Состояние хранится в `/var/lib/aicraft-usage`. |

Успешная проверка виртуальным игроком подтверждает серверную логику. Графику, удобство и стабильность реального клиента нужно проверять отдельно. Подписанный модуль исполняет Java-код на основном сервере и может включать код для клиентов. Автоматические проверки не гарантируют отсутствия всех ошибок и опасного поведения. Начинайте с закрытого доступа и сохраняйте резервные копии.

## Если что-то пошло не так

При сообщении «Агент: нет связи», зависшей очереди или пропаже индикатора начните с [проверки соответствующей службы](TROUBLESHOOTING.md).

- При ошибке запуска узла изучите `sudo journalctl -b -u aicraft-prepare@a -u aicraft-node@a -u aicraft-test-controller`. Подставьте `b` для второго узла. Проверьте доступную память, версию JDK и права на каталоги. Не переносите черновики в основной мир и не отключайте проверку подписей.
- Для смены ключа снова выполните `sudo python3 -I -B installer/set_key.py`. После завершения активных заявок перезапустите `aicraft-items`, `aicraft-test-controller` и `aicraft-engineer`. Если ключ раскрыт, сразу отзовите его у провайдера.
- При изменении моделей после установки согласуйте настройки в `/opt/aicraft-engineer/deploy/cloud_engineering_config.json`, `/opt/aicraft-pool/controller.json` и `/opt/minecraft-survival/config/aicraft-common.toml`. После остановки заявок перезапустите перечисленные службы и основной сервер.
- Для резервного копирования остановите приём заявок, дождитесь окончания текущих испытаний и остановите службы, таймер и текущий импорт статистики. Сохраните согласованный снимок `/opt/minecraft-survival`, `/opt/aicraft-*`, `/etc/aicraft` и постоянных каталогов `/var/lib/aicraft-*`, исключив временные `/var/lib/aicraft-nodes/{a,b}`. Храните копию с ключами и данными игроков в закрытом месте. При восстановлении сохраняйте владельцев и права доступа, возвращайте ключ выпуска вместе с подписанными модулями и подписями.
- Если первая установка оборвалась после создания пользователей, восстановите снимок чистой машины и устраните причину сбоя до повторной попытки. При проблеме на работающем сервере остановите проблемную публикацию и сохраните текущий прогресс игроков перед откатом. Не публикуйте рабочие каталоги, журналы, базы данных и диагностические отчёты без проверки на личные данные.
