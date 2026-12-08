# Search takes the Backdrop's dim, and no look of its own

Feedback asked to change Search's bar colour, and its background's colour and transparency. Most of that already followed *Settings → Appearance* (ADR 0033): the window's blur, and the field, suggestions and results drawn as cards in the card colour, card opacity, Card finish and Accent colour. The dim didn't. Search laid its own fixed black over the screen, 50% from Android 12 and 90% before, whatever the Dim slider said, so Search couldn't be made lighter or darker. Search now lays the Backdrop's dim, as the Panel does: the dim kept for a blur when the window under it blurs, and the one kept for no blur otherwise.

Over the lock-screen view, Search uses the dim kept for no blur. That view keeps the wallpaper sharp (ADR 0011), and a light dim meant for a blur would leave Search's suggestions header over a busy wallpaper. Opened over the Panel, Search's dim lies over the Panel's own, which pushes the Panel's cards back behind Search's.

This changes Search's look on installs that never touched Appearance: over a blur it is 20% dim instead of 50%, and without one 85% instead of 50% (Android 12+) or 90% (before). That is the look the Dim slider already described for Search.

Search keeps one look with the Panel and gets no settings of its own. *Settings → Search* gets a Look row saying so, with a button to Appearance, and Settings search finds Appearance when "search bar" is typed.

## Considered Options

- **Search-only overrides (a bar colour, a background colour and a dim), each starting at "Same as Panel".** Rejected for now: five more settings on a page about what Search finds, and Search and the Panel could stop looking like the same app, which ADR 0033 set out to keep. Revisit if people ask for a Search that looks different from the Panel, rather than for any control over it.
- **A coloured Backdrop (a tint in place of black dim).** Not part of this change. It would be a new Appearance setting for the Panel and Search together, and it needs a rule for keeping white section headers readable on a light tint.
- **Keeping 50% as Search's default and adding the slider on top.** Rejected: it's a second dim to explain, for a number that only existed because Search was built before Appearance.
