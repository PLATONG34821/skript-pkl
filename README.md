# skript-pkl

Apple [Pkl](https://pkl-lang.org/) configuration addon for Skript.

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
reload pkl "shop"
unload pkl "shop"
```

### Expressions
```skript
pkl value "items.sword.name" from "shop"
pkl list "items.sword.tags" from "shop"
pkl keys "items" from "shop"
pkl nodes "items" from "shop"
all loaded pkls
last pkl error
```

### Conditions
```skript
pkl "shop" is [not] loaded
pkl (path|value|list) "items.sword" exists in "shop"
```

## Commands
- `/skriptpkl list` — list loaded modules
- `/skriptpkl reload <id|all>` — reload from disk
- `/skriptpkl unload <id>` — unload from memory
- Alias: `/skpkl`

## Build
```bash
gradle clean test build
```
