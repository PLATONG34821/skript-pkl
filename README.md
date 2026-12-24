# skript-pkl

Apple [Pkl](https://pkl-lang.org/) configuration addon for Skript.

See the [Wiki](https://github.com/PLATONG34821/skript-pkl/wiki) for full documentation.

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
    set {_name} to pkl value "items.sword.name" from "shop"
    set {_price} to pkl value "items.sword.price" from "shop"
    loop pkl keys "items" from "shop":
        send "%loop-value%" to console
```

## Syntax

### Effects
```skript
load pkl "plugins/Skript/data/shop.pkl" as "shop"
load pkl "plugins/Skript/data/shop.pkl" as "shop" with properties "env=prod" and "mult=1.5"
load pkl "plugins/Skript/data/shop.pkl" as "shop" asynchronously
reload pkl "shop" [asynchronously]

load all pkl from directory "plugins/Skript/data/configs" [recursively] [with prefix "cfg_"] [excluding "*_schema.pkl"] [asynchronously]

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

## Commands
- `/skriptpkl list` — list loaded modules
- `/skriptpkl info <id>` — show source path, keys, and external properties
- `/skriptpkl reload <id|all>` — reload from disk
- `/skriptpkl unload <id|all>` — unload from memory
- Alias: `/skpkl`

## Build
```bash
gradle clean test build
```
