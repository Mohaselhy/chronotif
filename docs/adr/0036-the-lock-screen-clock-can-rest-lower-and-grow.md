# The lock-screen clock can rest lower and grow

The lock-screen view always put its clock at the top, 76 sp, with the Pile at the bottom (ADR 0011). Stock lock screens such as HyperOS's let the clock sit near the middle and draw it bigger, and someone moving between the two wanted Chronotif's to match. *Settings → Lock screen → Clock* gets two sliders: Clock position, from the top to the bottom of the room above Tap to unlock, and Clock size, 56 to 120 sp. The defaults (top, 76 sp) are the look from before, so nobody's lock screen changes until they move a slider.

A lowered clock gives way to what rests under it. At rest it sits where Clock position puts it, or higher, so at least 24 dp stays between it and the top of the Pile, the "N earlier" line, a call or a player, and never above the top. Once the list scrolls, it stays put until the list reaches it and is then pushed up and fades, as it does from the top. An opened Pile card too tall for the room under it pushes it up the same way. While a Media player's artwork rests large (ADR 0012), the clock goes to the top so the artwork keeps its room, and comes back down when the artwork goes. A player or call without artwork sits right under the clock in the list, so the clock rises to the top to clear it too.

The position is a percentage of the way down rather than named presets, so it can be set to match any wallpaper or stock clock. A small preview on the same page follows each slider as it moves: the date, the clock and an "N earlier" line over a stand-in wallpaper, as the view rests with nothing New, so the clock can go as low as the slider takes it. It's laid out at the screen's real size and drawn scaled down, placed by the same rule as the real view. It doesn't draw the real wallpaper, since reading it needs a storage permission Chronotif doesn't ask for. Changes show the next time the lock-screen view comes up.

## Considered Options

- **Top and Middle as two presets.** Rejected by the person who asked: a slider places it under a face or a skyline in a wallpaper, which a preset can't.
- **A position only down to two-thirds of the way.** Rejected: with nothing New only the "N earlier" line rests at the bottom, and the clock should be able to sit right above it. With cards, the clock rises to clear them anyway.
- **The clock staying put and the Pile clipping under it.** Rejected: the Pile's card is what the lock-screen view is for, and the clock already gives way to it when it's opened.
- **A lowered clock under the artwork, with the artwork shrinking to the room left.** Rejected: halving the artwork's room often drops it below the size worth showing, and the player falls back to its thumbnail.
- **A button that opens the full-size stand-in from the Tutorial.** Rejected: it takes a trip back to Settings for each change, where the inline preview follows the finger.
