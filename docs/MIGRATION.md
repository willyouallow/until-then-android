# Saves and settings / Перенос данных

Version 1.1.0 is a separate Android app, `com.polychroma.untilport`, signed with a
new permanent key. The v1.0.0 app, its saves and imported PCK remain separate.
There is no automatic access to its private data on stock Android: v1.0.0 has
neither an export function nor system backup enabled. Installing a new APK
cannot retroactively add export to an app signed with a lost key.

## Import without root

1. Obtain a backup ZIP previously exported by this loader, or ZIP the **contents**
   of an accessible PC save folder. Put `savegame.res` directly at the ZIP root.
2. Open the new app, choose **Saves & settings → Import backup ZIP**, and select it.
3. Confirm replacement of the current profile. A copy of the current profile is
   retained automatically; it can be exported using **Export previous backup**.
4. Select your original PCK if this is a fresh installation, then **Start game**.

Transferred files: `savegame.res`, `savegame.bak.res`, `settings.res`, `input.res`
and `store/<scene>/<database>.json` (including nested database folders).
Saves retain their original bytes; the loader does not rewrite story progress.
Only files present in the archive are restored; old profile files omitted from
it are removed, preventing a mix of two different playthroughs.

PCKs, extracted game content, translations, caches, Android preferences and
installation/patch journals are not user-data backups. Import those PCKs through
the normal PCK picker instead. A plain PC ZIP must contain only the listed user
files and optional `store/` directories; do not zip its parent directory or add
unrelated logs/cache files. Limits: 4,096 user files, 16 MiB per file, 128 MiB total.
The ZIP itself may be at most 136 MiB. Its central directory, file sizes and CRCs
are checked before the existing profile is changed; truncated ZIPs are rejected.

## Export without root

Save your game first, then open the launcher and choose **Saves & settings →
Export backup ZIP**. Android asks where to save it. Keep this archive outside the
app before uninstalling or moving phones. The export contains SHA-256 checksums.
The launcher closes its own engine before reading or replacing user data.
Interrupted imports are rolled back before the engine starts again.

For an already accessible save folder on a computer, the optional helper creates
the same backup format without requesting any extra access:

```sh
python tools/backup_user_data.py --source /path/to/save-folder --output UntilThen-backup.zip
```

This helper cannot read another Android app's private folder on a normal phone.
The developer's personal backup made with separately authorized access is not a
capability available to all users. Root is not used or requested by the APK.

## По-русски

Новый APK устанавливается отдельно. Старый APK не умеет экспортировать данные,
а его закрытые сохранения недоступны новому приложению на обычном телефоне.
Поэтому автоматический перенос старого прогресса без доступной копии невозможен.
Не удаляйте старую игру, если в ней остался нужный прогресс.

Без root можно перенести готовый ZIP из новой версии или сохранения ПК:
упакуйте содержимое папки так, чтобы `savegame.res` находился в корне ZIP,
затем откройте **Saves & settings → Import backup ZIP**. Переносятся сохранения,
их резервный файл, настройки, управление и папка `store/` с состоянием сцен.
Перед импортом текущий профиль сохраняется в резервную копию; получить её можно
через **Export previous backup**. PCK выбирается отдельно в обычном меню импорта.

Для следующих переносов используйте **Export backup ZIP** и храните архив вне
приложения. Удаление приложения удаляет и его внутренние резервные копии.
