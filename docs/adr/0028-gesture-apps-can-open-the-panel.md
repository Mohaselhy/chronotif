# Gesture apps can open the Panel

Gesture apps such as GMD Gestures and One Hand Control, and launchers such as Nova, run an app's shortcut or start one of its activities when their gesture fires. Search had both since ADR 0008; the Panel had neither, so a user who opens everything from a gesture app could bind Search or Settings but not the Panel. A Reddit user who uses GMD Gestures and One Hand Control asked for it.

Open panel is a second shortcut on a long press of the app icon, next to Search, and the exported activity it starts, with the action `app.chronotif.action.OPEN_PANEL`. The activity draws nothing and finishes at once; the Panel itself opens as the overlay it always is, so the app underneath keeps running. It opens the Panel, or closes it when it's open, so one gesture does both. Android shows the app icon's shortcuts to the default launcher only, so other apps find shortcuts the older way, through `ACTION_CREATE_SHORTCUT`: Chronotif answers it with two entries, *Chronotif panel* and *Chronotif Search*, each handing back the intent its shortcut starts. Starting the activity takes window focus, which closes an open Panel before the activity runs, so a Panel that closed in the last 0.6 seconds counts as open and stays closed. While locked it asks to unlock first, as the Quick Settings tile does, since the Panel shows what the lock screen may hide.

## Considered Options

- **A broadcast instead of an activity**: no window at all, but gesture apps offer shortcuts and activities, not broadcasts.
- **Open only, never close**: simpler, but a gesture app's gesture would reopen the Panel it was meant to close, since the gesture closes it by taking focus.
- **Open over the lock screen without unlocking**: the lock-screen view already shows what's allowed while locked; the Panel follows the tile.

## Consequences

- Anything on the phone can open the Panel, as anything can open Search. It shows only what the Panel already shows to whoever holds the unlocked phone.
- Closing the Panel with Back and using Open panel within 0.6 seconds leaves it closed. That's rare enough not to matter.
