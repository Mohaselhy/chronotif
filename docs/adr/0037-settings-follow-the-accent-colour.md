# Settings follow the Accent colour

Settings (its pages, App levels, the pickers and the Tutorial) took their colours straight from the phone's Material You palette, as Android's own settings do. The Panel, Search and the lock-screen view follow the Accent colour (ADR 0033), so the two could disagree. Some phones also make Material You colours that can't be changed: HyperOS on the Xiaomi 17T Pro made Settings brown while the Panel, the website and the promo videos are blue. Settings now follow the Accent colour as well. There's no separate setting: one colour picked under *Settings → Appearance* sets the whole app.

With the Accent colour left at *From your wallpaper*, Settings keep the phone's own tonal palettes from Android 12, and indigo before that, so nobody's Settings change until an accent is picked. A picked accent builds the same roles itself. Material 3 gives each role a tone, a lightness from 0 (black) to 100 (white): in dark mode the primary colour is tone 80 on a tone 10 page, and in light mode it's tone 40 on 95. Chronotif makes each tone in the accent's hue. The tone sets the luminance, so every pair has the same contrast whatever accent is picked, and a pale yellow or near-black from the colour picker gets the same contrast as Blue: primary on the page and text on primary at 4.5:1 or more. The primary colours keep the accent's own vividness, as far as sRGB can show it at each tone. The page, rows and secondary text are greys with a little of the accent's hue, less for a greyish accent and none for a grey one. Dark mode's primary from Blue comes out #a1c9ff, near the website's #8fbcff. Light or dark still follows Settings' own switch, and the error and done colours don't change.

Hue and chroma are OKLCH's. In CIELAB, the space Material's tone is defined in, blue drifts towards purple as it gets lighter. OKLCH keeps the hue, and luminance is still matched exactly. Picking an accent recolours Settings straight away, staying where the page was scrolled to.

## Considered Options

- **A Settings colour of its own.** Rejected: the Panel and Settings looking like two apps is what this fixes, and it would be one more setting to explain.
- **Building Settings from the wallpaper accent too, rather than using the phone's palettes.** Rejected: *From your wallpaper* is meant to look like the phone, and the phone's palettes are what its own settings use.
- **Blue as the default accent for new installs.** Not part of this change. It would change the Panel's default look too.
- **Copying Google's Material Color Utilities (HCT).** Rejected for its size: over a thousand lines for the same tones and contrast, with only small differences in colour. Chronotif has no library dependencies, and Android's copy of it isn't public API.
- **Recolouring Android's own dialogs, such as the colour picker's.** Not possible from code: their colours come from the device's theme, which an app can only change by setting a fixed theme in its resources.
