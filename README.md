<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/logo-dark.png">
    <source media="(prefers-color-scheme: light)" srcset="assets/logo.png">
    <img alt="skript-pkl" src="assets/logo.png" width="280">
  </picture>
</p>

<p align="center">
  <a href="https://github.com/PLATONG34821/skript-pkl/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/PLATONG34821/skript-pkl/actions/workflows/ci.yml/badge.svg"></a>
  <a href="https://github.com/PLATONG34821/skript-pkl/releases/latest"><img alt="Release" src="https://img.shields.io/github/v/release/PLATONG34821/skript-pkl"></a>
  <a href="LICENSE"><img alt="License" src="https://img.shields.io/github/license/PLATONG34821/skript-pkl"></a>
  <a href="https://github.com/sponsors/PLATONG34821"><img alt="Sponsor" src="https://img.shields.io/badge/sponsor-GitHub-ea4aaa?logo=githubsponsors&logoColor=white"></a>
</p>

<p align="center">
  <a href="https://forums.skunity.com/resources/skript-pkl.1923/"><img alt="Download on skUnity" src="https://img.shields.io/badge/download-skUnity-de2121"></a>
  <a href="https://www.spigotmc.org/resources/skript-pkl.141877/"><img alt="Download on SpigotMC" src="https://img.shields.io/badge/download-SpigotMC-ed8106?logo=spigotmc&logoColor=white"></a>
  <a href="https://modrinth.com/plugin/skript-pkl"><img alt="Download on Modrinth" src="https://img.shields.io/badge/download-Modrinth-00af5c?logo=modrinth&logoColor=white"></a>
  <a href="https://hangar.papermc.io/PLATONG34821/skript-pkl"><img alt="Download on Hangar" src="https://img.shields.io/badge/download-Hangar-004ee9"></a>
</p>

<p align="center">
  <a href="https://github.com/PLATONG34821/skript-pkl/wiki"><img alt="Wiki" src="https://img.shields.io/badge/docs-wiki-green"></a>
  <a href="https://docs.skunity.com/syntax/search/addon:skript-pkl"><img alt="Docs on skUnity" src="https://img.shields.io/badge/docs-skUnity-de2121"></a>
  <a href="https://skripthub.net/docs/?addon=skript-pkl"><img alt="Docs on Skript Hub" src="https://img.shields.io/badge/docs-skriptHub-3EBBB1"></a>
</p>

<p align="center">
  Apple <a href="https://pkl-lang.org/">Pkl</a> configuration addon for Skript.
</p>

---

## Requirements
- Java 21+
- Paper 1.21.1+ (Folia is not supported)
- [Skript](https://github.com/SkriptLang/Skript) 2.15+ (Skript 2.17.2 itself needs Paper 1.21.5+)

## Example

`plugins/Skript/data/shop.pkl`
```pkl
currency = "Coins"
cooldown = 5.s

items {
  ["sword"] {
    name = "Iron Sword"
    price = 150
    tags { "weapon"; "starter" }
  }
}
```

```skript
on load:
    load pkl "plugins/Skript/data/shop.pkl" as "shop"
    watch pkl "shop"

on pkl reload of "shop":
    set {_name} to pkl value "items.sword.name" from "shop"
    send "Shop reloaded! Featured: %{_name}%" to console
```

## Syntax

### Effects
```skript
load pkl "plugins/Skript/data/shop.pkl" as "shop" [with properties "env=prod"] [with env "MODE=live"] [asynchronously]
load pkl text "price = 100" as "inline_cfg"
reload pkl "shop" [asynchronously]

load all pkl from directory "plugins/Skript/data/configs" [recursively] [with prefix "cfg_"] [excluding "*_schema.pkl"] [asynchronously]

watch pkl "shop"
unwatch pkl "shop"
unwatch all watched pkls

unload pkl "shop"
unload all loaded pkls
```

### Expressions
```skript
pkl value "items.sword.name" from "shop"
pkl list "items.sword.tags" from "shop"

pkl keys "items" from "shop"          # direct keys (omit path for root)
pkl nodes "items" from "shop"         # direct full paths
pkl all nodes "items" from "shop"     # recursive paths (alias: pkl nodes with keys)

pkl size of "items" from "shop"       # or: pkl size from "shop"
pkl type of "items.sword.price" from "shop"
pkl render "shop" [at "items.sword"] as (json|yaml|pcf|properties)

all loaded pkls
last pkl error
```

### Conditions
```skript
pkl "shop" is [not] loaded
pkl (path|value|list|map) "items.sword" exists in "shop"
pkl "shop" is [not] empty
pkl (path|node|list|map) "items.sword.tags" in "shop" is [not] empty
```

### Events
```skript
on pkl load [of "shop"]:
on pkl reload [of "shop"]:
on pkl error [of "shop"]:
```

## Commands
- `/skriptpkl list` — list loaded modules
- `/skriptpkl info <id>` — show source path, watch status, keys, and properties
- `/skriptpkl reload <id|all>` — reload from disk
- `/skriptpkl unload <id|all>` — unload from memory
- `/skriptpkl watch <id>` / `unwatch <id|all>` — toggle auto hot-reload
- `/skriptpkl config` — reload `config.yml`
- Alias: `/skpkl`

## Documentation
See the [Wiki](https://github.com/PLATONG34821/skript-pkl/wiki) for full documentation, recipes, and troubleshooting.

## Build
```bash
gradle clean test build
```
