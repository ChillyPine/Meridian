# Custom name colors

`name_colors.json` is fetched by every Meridian client on startup
Edit it on `main` and changes show up in-game within about
10–15 minutes (GitHub caches raw files for ~5 min). Run
`/md namecolors reload` to pull(test) right away.

```json
{
  "players": {
    "TheirIGN": {
      "colors": ["#6274E7", "#133A94"],
      "bold": true,
      "italic": false,
      "underlined": false
    }
  }
}
```

- **key**: the player's in-game name. Capitalization must match exactly (`ChillyPine`, not `chillypine`). If they change their name, update the key here.
- **colors**: one or more `#RRGGBB` hex colors. One color gives a solid name; two or more blend into a gradient across the name.
- **bold / italic / underlined**: optional, default `false`.

If the JSON is invalid, clients keep the last list they loaded, so a typo won't wipe everyone's colors. Still, check it with a JSON validator before you push.
Developer colors are hard-coded in `NameGradients.kt` and work even when this file can't be reached.

# Quiz answers

`quiz_answers.json` is fetched the same way (refreshes every 10 minutes, `/md quiz reload` to pull now). It feeds the **Quiz Hud Answer** line.

```json
{
  "What is the status of Bonzo?": ["New Necromancer"],
  "Which of these monsters only spawns at night?": ["Zombie Villager", "Ghast"]
}
```

- **key**: the question exactly as it appears in chat. A question that wraps onto two lines can be the first line only (matched as a prefix).
- **value**: every option text that counts as correct. Matching ignores case.
- "What SkyBlock year is it?" is calculated in the mod and doesn't need an entry.
