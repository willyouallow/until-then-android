# Until Then Android Loader 1.1.0

**Important: new package and signing key.** The old v1.0.0 signing key is no
longer available. This release uses `com.polychroma.untilport` and installs
alongside the old app; it cannot update v1.0.0 in place. The old installation
is retained. Select your original PCK once in the new app. Future releases of
this new package will use the same new signing key for normal updates.

**Save migration does not require root:** use **Saves & settings** in the launcher
to import/export backup ZIPs or import a ZIP of PC save-directory contents
(`savegame.res` at the archive root). Saves, settings, controls and `store/`
scene state are included. Import validates the archive, keeps a backup of the
current profile, and rolls back interrupted imports. PCKs and caches are excluded.

**Old Android saves are not transferred automatically.** v1.0.0 has no export
feature and disables system backup. On a normal Android phone the new app
cannot access that app's private data. Keep v1.0.0 if you need its progress and
have no accessible backup. New backup/export support does not unlock old saves.

**По-русски:** новый APK ставится рядом со старым, а не поверх него: прежний ключ
подписи утрачен. Старую игру удалять не нужно. Перенос ZIP сохранений, настроек,
управления и состояния сцен работает без root. Автоматически извлечь закрытые
данные старого APK на обычном телефоне нельзя: нужен доступный архив либо
сохранения ПК. Для новой установки снова выберите свой оригинальный PCK.

Fixes the chapter 2 progression blocker after taking out the garbage. The native
Ink runtime now preserves shared story flags and interaction counts between
short dialogues, allowing the hallway to unlock normally.

Also includes:

- Touch controller navigation and virtual cursor fixes; held directions release
  when the app loses focus or the control layout changes.
- In-game phone screen cleanup and FMOD volume/pause/listener fixes.
- Verified, resumable PCK import, interrupted-install recovery and automatic
  patch updates for an existing import.
- Strict compatibility checks before patching; errors keep the engine from
  starting with a partially patched pack.
- Import/export of user-data backups through Android's document picker, automatic
  pre-import backups, and process-death recovery of save imports.

Install the updated APK and use your own original `UntilThen.pck`. The APK does
not include the game's PCK, extracted game scripts or a translation pack.
Future updates of the new package retain its imported PCK and user data.

Requirements: Android 7.0+, ARM64 and Vulkan 1.0. Tested pack: Godot 4.1.4,
211,483 entries, original size 3,488,040,345 bytes.

Validation: the chapter 2 bug was reproduced with the old native library; the
fixed library passed checks on the original scene script, shared flags/counters,
isolated story state and stories without globals. The installer passed 15
integration/crash scenarios and four full-pack installation/migration scenarios.
Full game and DLC playthroughs have not been completed.
Save-transfer tests cover round trips, prior-profile restore, plain PC ZIPs,
malformed/oversized archives, paths escaping the save folder, checksum/CRC errors,
and recovery after forcibly terminating the importing JVM. The new backup menu
has not been exercised through the phone UI.

Source and detailed validation notes are included in the repository under
`docs/BUILD.md` and `docs/TEST_RESULTS.ru.md`.
