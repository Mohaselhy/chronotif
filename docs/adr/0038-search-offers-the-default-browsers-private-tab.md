# Search offers the default browser's private tab under the web row

Supersedes ADR 0008 in part: the web row gets a private twin.

A user asked in Feedback for Chrome's *New tab* and *New Incognito tab* shortcuts in Search. Trying a first version, the user said the private tab shouldn't need a keyword: after typing *newjeans*, the choices should be the browser and the browser in private. A new tab needs nothing new, because the web row already opens one. Chrome and Brave open a link from another app in a new tab unless the app names itself (`IntentHandler.getTabOpenType`), and Chronotif doesn't. Firefox opens a new tab unless the same page is already open (`TabIntentProcessor`, `selectOrAddTab`).

So under the web row there's now a **Private row**: the same search, or the same address, in a private tab of the default browser. It shows after every result, as the web row does, whenever the default browser has a way in. What each browser allows is in [the research](../research/browser-tab-shortcuts.md):

- **Firefox** (and other builds of it) takes the link with its `private_browsing_mode` extra and opens it in a private tab: *Search “newjeans” in a private tab*.
- **Chrome and other Chromium browsers such as Brave** don't take a link into Incognito from another app. Their exported Incognito launcher opens only an empty Incognito tab. The row still shows, because an Incognito tab one tap away is what the request asked for, but it says what it does: *New Incognito tab in Chrome · copies “newjeans”* (*New private tab in Brave · …*). Tapping it copies what was typed, then opens the empty tab. Tapping the browser's address bar there offers the copied text, so the search is one tap further away rather than lost. The user picked this after trying the empty tab alone. The copy is marked sensitive, so Android 13's copy preview doesn't show it, and it happens only after unlocking. A row that looks like it searches and then drops the query would be worse than an honest one.
- A default browser with neither, or with Incognito turned off by a policy or parental controls, shows no Private row.

On the lock screen, the Private row asks to unlock first, like every open from Search, and Chrome ignores links while locked anyway. Opening it counts as a web search in Usage data, so no new field is added.

## Considered Options

- **Keyword rows (type *incognito*, *new tab*, *chrome private*)**, the first version: they need a word the user has to know, *new* clashes with other searches, and a *New tab* row duplicated the web row. Dropped rather than kept beside the Private row, since two ways to the same tab is one more thing to explain.
- **A Private row for every installed browser**: three lines under every query on a phone with Chrome, Brave and Firefox, and the Chromium ones can't carry the query anyway. The default browser is the one the web row uses, so its twin is the one that belongs there.
- **A small private button on the web row instead of a row**: saves a line, but a bare icon doesn't say which browser, or that Chrome's opens empty, and it's a small target.
- **An empty private tab without copying**: tried first. The user found retyping the search worse than one extra tap to paste it.
- **No row for Chrome and Brave**: honest, but loses the Incognito shortcut the Feedback asked for.
- **Incognito Custom Tabs for Chrome**: they'd carry the query, but Chrome accepts them from other apps only behind a flag that's off by default (`kCCTIncognitoAvailableToThirdParty`), and they open inside Chronotif rather than in the browser.
- **Reading the browser's launcher shortcuts**: needs the default launcher or assistant role, which ADR 0008 ruled out.

## Consequences

- The row depends on parts of other apps that aren't documented API. If a browser drops them, the row disappears rather than failing, since it shows only while the default browser still has them.
- With Chrome or Brave as the default, the private row puts the search on the clipboard, where other apps that read the clipboard can see it, as with any copy.
- Someone whose default is Firefox but who wants Chrome's Incognito still uses Chrome's own icon shortcut. Search opens Chrome itself.
