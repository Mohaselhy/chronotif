# Appearance changes colour and see-through, not layout

People asked for visual customisation: background blur, transparency sliders, frosted glass and colour selectors. *Settings → Appearance* offers a Style (Classic, Frosted, Solid, Clear, Soft, Deep, Smoked, Bright), the Backdrop's blur and dim, card opacity, an Accent colour and a card colour. It changes how the Panel, Search and the lock-screen view look, never what shows, where, or in what order. With nothing picked, everything looks as it did before the page existed, apart from text on a light accent (below).

Frosted is see-through cards over the window's blur, not each card blurring what is behind it. Android offers apps a blur behind a whole window (`FLAG_BLUR_BEHIND`, Android 12+) and a blur of a view's own drawing (`RenderEffect`), but no blur of what lies under one view. Faking one would mean copying the screen for every frame the list moves, which costs a slow phone its frame rate and needs screen-capture permission. With the window blurred, a see-through card shows a softened version of what's behind it, which is what frosted glass looks like.

The Backdrop applies to the Panel and Search only. The lock-screen view keeps the bare wallpaper (ADR 0011), as the stock lock screen does, and blurring it would hide the one thing a lock screen is decorated with. Its cards still take the card opacity and colours, so the Panel and the lock-screen view look like the same app.

The Accent colour is the wallpaper's (Material You, the default), one of five fixed colours, or one made with a colour picker: Hue, Vividness and Shade. Shade sets how bright the colour looks and stops short of white and black, where it would vanish on light or dark cards. Text and icons on the accent, such as counts and Send, stay white unless the accent is too light for white to read (under 3:1), and then turn black. That applies to the wallpaper's accent too, which is often light enough to get black text: the one change to the look from before. Cards are Neutral, Tinted or Pure, and text colour isn't a setting: it stays black or white for light or dark mode. Card opacity stops at 40%: below that, text on a card over a busy app can't be read even with a blur.

The dim is remembered separately for a blurred and an unblurred Backdrop. Without a blur, the light dim that suits one would leave the list on top of a sharp, busy app. A phone can lose its blur without the user doing anything, for example when Battery saver turns it off. Chronotif then uses the dim kept for no blur, and a Panel kept between opens (ADR 0009) is built again when the phone's blur turns on or off.

## Considered Options

- **A picker over every colour, and a text colour setting.** Rejected: near-white or near-black accents, or a chosen text colour, can make the Panel unreadable. The picker leaves out only those ends.
- **Blurring the lock-screen wallpaper.** Rejected for now, as above.
- **Light or dark for the Panel apart from the phone.** Not part of this change. Settings has its own light/dark switch. The Panel follows the phone.
