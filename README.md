# Recipe Book Ferret

## Features
This simple quality-of-life mod makes recipe books from crafting tables and player inventory consider and use contents of nearby chests when determining which recipes can be crafted. 

There is no in-game UI. It all happens automatically.

If a recipe is deemed craftable based on the player inventory + container contents, when the player clicks on the recipe book entry's icon, ingredients will be pulled from containers if necessary to fill the crafting grid.

If the player closes the crafting screen while container-sourced ingredients are still inside the crafting grid, those items are returned to their original container.

### Currently Covers:
- Regular chests (including copper chests)
- Shulker Boxes
- Ender Chests (optional, off by default)
- Chests inside Boats or Minecarts
- ..theoretically any in-world Entity with the 'Container' tag.

### ModMenu Options:
- container search area size: default search area is a 10x10x10 block space around the *player* (not the crafting table). This can be expanded up to 32x32x32, or reduced to 1x1x0.
- toggle EnderChest inclusion in container search. Defaults to off.

### Compatibility & Limitations: 

- **Currently only supports single player worlds. Multiplayer/Server support has not been implemented or tested yet.**
- Not tested with alternate crafting table-like items from other mods (example: Conquest Reforged's Sawhorse)
- Vanilla MC Furnace recipe books are able to see the contents of nearby containers (and will show matching recipes as craftable), but items will not be pulled into the furnace crafting grid when you click on the recipe icon.
- Does not consider the contents of Bundles in player inventory or inside chests (but I am investigating if this is possible).
- Does not currently work with Donkey Saddle Chests.

## Built for: 

- Minecraft 1.21.11 
- Fabric Loader 0.18.4 
- Fabric API 0.141.2+1.21.11

## Other Mod Requirements:
 - YACL 3.8.2+
 - ModMenu 17.0.0-beta.2+

## License

CC0
