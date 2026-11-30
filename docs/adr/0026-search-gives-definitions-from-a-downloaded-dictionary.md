# Search gives Definitions from a dictionary downloaded on request

Supersedes in part ADR 0008, which ruled out a dictionary because it needed a third-party service that sees what's looked up.

The user wanted Spotlight's dictionary: a word typed into Search shows what it means. Spotlight gives definitions from a dictionary on the phone, and Chronotif does the same, so nothing typed leaves the phone and Search's promise holds. The English data is Open English WordNet (CC BY 4.0, about 136,000 words and phrases), credited under the switch and in the README. It is about 6 MB to download and 15 MB on the phone. That is too much to push on everyone, so *Settings → Search → Definitions* is off until turned on, an exception to ADR 0015's "on for new installs". A `define …` question without the data offers to download it. Turning the switch off asks before deleting the data. The file is a GitHub release asset whose address and SHA-256 are fixed in the app, the same host the updater uses. A bare word shows its Definition below Files so that app names such as *camera* or *clock* keep the apps first. An explicit `define …` puts the Definition in the answer slot.

## Considered Options

- **An online API** (dictionaryapi.dev, Wiktionary's REST definitions): needs no storage and has richer entries. But every word typed, prefixes of names and passwords included, goes to a third party, nothing works offline, and both services are fragile: one has no terms and runs on donations, the other is experimental and being retired.
- **Bundle the data in the APK**: no download step, but every install grows by 5–8 MB for a feature many people won't use.
- **Hand the word to an installed dictionary app** (`ACTION_DEFINE`, `ACTION_PROCESS_TEXT`): costs nothing, but few phones have such an app, and it can't show an answer inside Search.
- **On by default, as with currency rates (ADR 0015)**: people would meet the feature without a switch, but a new install would download 6 MB it was never asked for.
- **Indonesian definitions**: KBBI's copyright doesn't allow redistribution, Wordnet Bahasa's definitions are sparse, and Indonesian Wiktionary's quality is unproven. English only for now.

## Consequences

- Chronotif's network code grows to a fifth piece, download-only. `CONTRIBUTING.md`, the README, About and the website's network promise name it.
- A newer WordNet arrives with an app update that changes the fixed address and hash. Phones with Definitions on download it on Wi-Fi when the battery isn't low, and keep answering from the old data until the new data is ready.
- WordNet's entries are short and have no pronunciation or etymology. The web row below covers more.
