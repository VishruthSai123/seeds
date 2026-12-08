# Moving to Seeds

Seeds is the product name for this build. This is a display rebrand:
your bots, chats, memory, routines, pairing and data stay where they are.

## What changes

- The app is called Seeds in the window, menus, About box, installers, phone
  app label, docs and notifications.
- New installs get a helper bot called **Sprout** instead of MausBot. Existing
  bots keep their names.
- The app icon and web/PWA icon are the new cursor-orbit tile.

## What does not change

- The data folder (`~/.openmausbot`) and `OMB_*` environment variables.
- The desktop and Android application ids, so existing installs keep updating.
- The desktop profile folder (`%APPDATA%\OpenMausBot`, `~/Library/Application
  Support/OpenMausBot`, `~/.config/OpenMausBot`): window state, logs, saved
  accounts and the updater cache stay there.
- Existing pairings, `openmausbot://` links and `omb_pair_` credentials.
- The Apache 2.0 licence and attribution (see `NOTICE`).

The phone app accepts both `openmausbot://pair` and `seeds://pair`. New QRs keep
the old scheme for one release so an older phone can still scan them.

## Install folders

- **Windows:** new installs go to `%LOCALAPPDATA%\Programs\Seeds`; the installer
  keeps the same app id and update feed. If an old copy remains beside it, keep
  it until the new app shows your bots, then remove the old one.
- **macOS:** the app bundle is `Seeds.app`. The bundle id is unchanged, so the
  update feed and saved data still apply.
- **Linux:** packages now install under `/opt/Seeds`. Remove the old
  `/opt/OpenMausBot` package after the new one starts and shows your bots.
- **Android:** same application id and version, so it updates in place; the
  label, icon and in-app copy are Seeds.

Windows may ask once for firewall access for `Seeds.exe`. Allow it on the
private network so the phone companion can reach this computer; without it,
pairing over Wi-Fi cannot connect.

## Optional cleanup later (v2.0)

A future major release can move the data folder to `~/.seeds`, issue
`seeds_pair_` credentials, switch the QR scheme, and change the app ids. That
release must ship an import screen and keep the old app available for at least
90 days; do not do it as part of a display rebrand.
