# Reddit trailer

A 76.5 s app trailer for Reddit, in three openings and two frames, built from `trailer/reddit.html`.
Phone takes are recorded on the 17T Pro in demo mode; everything around them is drawn on the page.

| Version | Opening (0–7 s) |
|---|---|
| `cut=A` | Movie: black title cards, letterbox bars, a slow push on the stock shade, "One rule.", then the snap. |
| `cut=B` | Kinetic: four labels slam onto the stock shade, a flash, then the snap. |
| `cut=C` | Hybrid: A's two title cards, then B's labels. |

`h=1350` is the 4:5 feed frame, `h=1920` the 9:16 one. `./reddit-frames.sh` turns the takes into
cropped frames, then `./reddit-render.sh` renders all six, each silent and with music, into
`out/reddit/chronotif-reddit-<cut>-<h>[-silent].mp4`.

Music: "Pantheon" by HoliznaCC0 (CC0 1.0), reused from the Search video, from 8 s into the track.

## Body (the same in every cut)

| Time | Scene | Source |
|---|---|---|
| 7–19 | Panel: edge-handle swipe, New and Earlier, a message lands on top, a Conversation stack opens | take `r-panel` |
| 19–25 | Android and Chronotif side by side, the same notifications | drawn |
| 25–39 | Lock screen: the Pile, swipe up, swipe a card away, hold the flashlight, hold the camera, the shortcut's choices | takes `r-lock`, `l-picker` |
| 39–55 | Search over a demo app: a typed number, `define serendipity`, `100 usd in eur`, the web row | take `search` |
| 55–67 | Five edge-handle and panel gestures, then the Gestures picker | takes `g-*` |
| 67–71 | "Your notifications never leave your phone." "Free and open source." | drawn |
| 71–76.5 | End card: logo, chronotif.com | drawn |

The stock shade and the before/after follow the same rules as `vs.html`: only real stock
behaviour (an old like above a reminder from just now, an ongoing backup pinned on top). The
Chronotif side follows `docs/notification-behavior.md`.

The status-bar swipe isn't in it: it needs Chronotif's accessibility service, which banking apps
refuse to run beside, so it isn't the way in to show first.

## Takes

Filmed on the 17T Pro on 7 Dec 2026 with the scripted runs below; each frame was checked. The
debug build had the Glass style, the Blue accent (Settings follow it, #147) and the Button edge
handle at 45% opacity.

| Take | Shows |
|---|---|
| `r-panel` | Backdrop, edge-handle swipe, a Hiking crew message lands in New, Maya's stack opens |
| `r-lock` | Wake onto the Pile, unfold, a card swiped away, flashlight on and off, camera (lens down on a table; dark from 13.4 s) |
| `l-picker` | The Right shortcut's choices, with the made-up apps listed |
| `search` | Backdrop, edge-handle tap, `+1 555 0142`, `define serendipity`, `100 usd in eur`, `best hiking trails near me` |
| `g-hdown`, `g-htap`, `g-pull`, `g-hold`, `g-sleep` | One gesture each, from the backdrop |
| `g-picker` | Edge handle settings: Double-tap set to Flashlight |

## Keeping the phone private

- Takes are made as in `README.md`: demo mode, the stable app's listener paused, Do Not Disturb,
  the default wallpaper. Frames are extracted to `raw/reddit/frames/<take>/` with the status bar
  and the Sidebar handle cropped off.
- Search is filmed with the debug app's Contacts, Calendar and Files permissions never granted.
  Demo mode leaves the phone's apps out of Search and the shortcut and gesture pickers, since
  typing a query would otherwise flash matching apps for a few frames.
- Every take starts on `scenes.sh backdrop` and nothing is closed while recording: one Back too
  many lands on the home screen.
- The camera is filmed with the phone lying screen up on a table, so the lens sees black. The viewfinder is filled in the edit with a stock
  clip (no people, no logos); its page and licence are recorded below.

## Stock footage

| Clip | Source | Licence |
|---|---|---|
| `raw/reddit/dog.mp4`, a dog running towards the camera in a snowy garden (5 s, 1080×1920) | [Pexels 10871101](https://www.pexels.com/video/dog-running-on-snow-in-garden-10871101/) | Pexels licence: free to use, no credit required |
