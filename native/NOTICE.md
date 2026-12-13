# Attribution

JixOne's native Android app is a fork of **Metrolist**
(<https://github.com/metrolistgroup/metrolist>), which is itself descended from
InnerTune. Metrolist is licensed under the **GNU General Public License v3.0**,
and so is this fork — see `LICENSE`.

Everything that makes music actually play on a phone comes from upstream: the
Media3 playback service, the InnerTube client, the Room database, downloads,
the media notification and lock-screen controls, and the sync with a YouTube
Music account. That is the whole point of forking rather than rewriting — those
parts took years to get right and reimplementing them would only reproduce
their bugs.

What is JixOne's own: the identity (name, icon, palette), the Persian themes
and artwork, and the Farsi-first, right-to-left interface.

Upstream changes are pulled in rather than diverged from, so fork-specific
edits are kept small and localised on purpose.
- tinypinyin (com.github.promeg.pinyinhelper), Apache License 2.0 —
  vendored as Java sources under
  app/src/main/java/com/github/promeg/pinyinhelper/ since JixOne 6.0
  (the jitpack binary artifact is broken). Copyright 2015 guyacong.
  https://github.com/promeG/Tinypinyin


## Icons

The in-app icons are from [Phosphor Icons](https://phosphoricons.com)
(`@phosphor-icons/core` 2.1.1), MIT License, Copyright (c) 2023 Phosphor Icons,
converted to Android vector drawables.

## Connect without filter

- **Derafsh** — https://github.com/Mehinator/Derafsh (MIT License, © Mehinator).
  JixOne uses Derafsh's free, regularly tested server list, and its share-link
  to Xray config conversion was ported to Kotlin
  (`app/src/main/kotlin/com/metrolist/music/unblock/XrayConfig.kt`).
- **Xray-core** — https://github.com/XTLS/Xray-core (Mozilla Public License 2.0),
  the build published at https://github.com/patterniha/Xray-core (the same one
  Derafsh ships). The unmodified binary is downloaded at build time, checked
  against a pinned SHA-256 and packaged as `lib/<abi>/libxray.so`.
