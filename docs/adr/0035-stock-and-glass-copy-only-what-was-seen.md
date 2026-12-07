# Stock and Glass copy only what was seen on a real phone

HyperOS 4 redrew its notification shade as glass: cards that are a thin light veil over a strong blur, lighter than the gaps between them, with a bright rim that takes the colour of what's behind and a soft glow inside the edge. People asked for that look, and for one that follows the phone's own shade. *Settings → Appearance* gets two Styles, Stock and Glass, and a Card finish (Flat or Glass) that the Styles set and that a slider leaves alone. Classic stays the default, so nobody's look changes until they pick one (ADR 0033).

Glass is drawn, not refracted. Android gives an app no blur or lens of what lies under one view (ADR 0033), so the veil, rim and glow are drawn once per card over the window's blur. A half-transparent rim over that blur picks up the colour behind it without reading the screen. The one thing left out is the rim brightening where the scene behind is bright. A tilt-following highlight (gyroscope while the Panel is open) and AGSL lens shaders were left out too: they cost battery and frame time on slow phones and add little over a blurred backdrop.

Glass replaces the card colour and card opacity, which are greyed out while it's on. A 10% veil reads only over a strong blur, so where there is none (the lock-screen view on its bare wallpaper, ADR 0011, or the Panel when Battery saver drops the blur) a dark layer sits under the veil. In light mode the veil and rim are stronger, so a card doesn't vanish into a light blur.

Stock reads the phone's system version each time the Panel is built (`ro.mi.os.version.name` on HyperOS), so an update from HyperOS 3 to 4 turns it into glass by itself. It copies only looks checked on a real phone: HyperOS 4 is Glass. Every other phone gets Classic with the phone's system card colours, which makes Stock the one Style that changes colours. A phone family gets its own Stock look when someone sends a screenshot to check it against.

The finish covers every rounded surface on the Panel, Search and the lock-screen view: cards, the layers peeking under a stack, the media player, Search's field and rows, and the Clear pill. Settings stays Material 3, and the edge handle keeps its own Look.

## Considered Options

- **Stock tuned by hand for One UI, Pixel and HyperOS 3 from memory.** Rejected: with no phone to check against, a guessed copy is worse than an honest Classic.
- **Glass as just another Style's numbers.** Rejected: the rim and veil aren't a blur, dim or opacity, and moving a slider would have dropped them.
- **Blurring the lock-screen wallpaper, as HyperOS 4 does under its glass.** Still a separate decision (ADR 0033); the dark layer keeps text readable without it.
