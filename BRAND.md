# Seeds brand

- **Product name:** Seeds, always singular in prose: “Seeds is your AI team.”
- **Tagline:** Your own team of AI agents, in a chat app.
- **Hackathon line:** Call your AI team in your language.
- **Default helper bot:** Sprout. New installs get Sprout; an existing bot keeps
  the name its person gave it.
- **Cloud:** Seeds Cloud. **Relay:** Seeds Relay. **Voice:** Seeds Voice.
- **Casing:** Seeds in UI and prose; `seeds` in new package names and paths.
- **Look:** a white cursor-rocket in orbit with a spark on a near-black tile. The mark works at 16px and is used on light and dark surfaces.
- **Voice:** calm, direct, second person. “Your bots”, “your computer”, “your
  team”. Never call the product “the platform”.

## What this release renames

Visible names, window and app titles, installer display names, tray/About copy,
the web manifest and icons, Android app label and icons, docs, README, package
metadata, and user-facing strings in every shipped locale.

## What stays for compatibility

These are functional identities, not display branding. Changing them in one
release would strand installs or break pairing, so they keep their old names:

- desktop app id `com.openmausbot.app` and Android application id
  `com.openmausbot.companion`;
- data folder `~/.openmausbot`, existing `OMB_*` variables and existing
  `omb_pair_` / `omb_sess_` credentials;
- the desktop profile folder Electron uses for window state, logs, accounts and
  updater cache (the old `OpenMausBot` folder);
- `openmausbot://` pairing links (the app now also registers and parses
  `seeds://`);
- the upstream licence and attribution (see `NOTICE`);
- package scopes in old lockfiles and published URLs.

`Seeds` is a common word. Before a store launch, check the trademark and the
domain/handle availability, and use a distinctive lockup such as “Seeds AI” if
the bare name is taken.
