# Changelog

## 0.43.0

- Add config migration utilities

## 0.44.0

- [26.4] port to 26.4
  - Codecs want T:Any now
  - Remove ArgumentTypeInfo related utilities as MC removed em
  - StructureStart in vanilla no longer saves id, so do it manually for the tracking
  - jigsaws take MaxDistance object now
  - misc signature changes
  - deps and gradle update
  - (Missing 26.4 KFF, will release in same version when it is out)

## 0.43.0

- Add config migrator to simplify port to YACL in my mods

## 0.42.4

- Fix neoforge toml

## 0.42.3

- Fix player data on respawn
- fix crash if running scheduled task inside scheduled task

## 0.42.2

Attempt fixing ATs again

## 0.42.1

Change some AT/AW stuff to mixins so it doesn't break some usecases with neoforge (mainly persistent data)

## 0.42.0

Update to 26.3

## 0.41.0

Add IntToBooleanSerializer

## 0.40.0

Add TrackendEntityData to sync entity data between server and client.

## 0.38.1

Fix serializer codecs

## 0.38.0

Update to 26.2

## 0.37.2

Fix position usage in structure spawning and related

## 0.37

Updated to 26.1

## 0.36

Added
- int tick conversion method

Fixed
- 1.21.1 dependencies

## 0.35

Added
- Allow server-side localization, by adding strings in data/<mod>/lang/<lang_code>.json
  or any combination of folders and JSON files under the data/<mod>/lang/<lang_code>/ folder
  (see example in the test-neoforge branch)

## 0.34

Changed
- Add variant of `runWhenServerStarted' without requirement of server instance
- FxSavedData: add deprecated files check option and preload hook option

## 0.33.2

Fixed
- `EventOnce` related methods work properly in Neoforge

## 0.33.1

Changed
- `RegistryDelegate` logs registrations

## 0.33.0

Added
- `RegistryDelegate` and `registryDelegate` to simplify registration cross-loader

Fixed
- Neoforge networking service

## 0.32.1

Fixed
- Neoforge event registration

## 0.32.0

Added
- Networking registrator, to support cross-loader packet and handler registration

## 0.31.0

Added
- Included [kotlin-events](https://github.com/svby/kotlin-events)
- Custom event utilities

## 0.30.0

Major change
- Neoforge support! Tentative, will need further testing
- Rename to FilloaxLib (except package names for sanity)

## 0.29.0

Added
- Simple networking API

Internal
- Switch from Minivan to ModDevGradle, actually works when using common module outside

## 0.28.1

Internal
- Switch from VanillaGradle to Minivan, should speed up first/github build

## 0.28 [1.21]

Changed
- Update to 1.21, which led to next changes:
- Change constructor and builder for ForcePosJigsawStructure

Removed:
- Remove FxSinglePoolElement as its main purpose was selectively disabling waterlogging
  and you can do that in vanilla SinglePoolElements now.

---

[Previous versions not changelogged]