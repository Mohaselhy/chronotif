# Search's Suggestions can be turned off

Before anything is typed, Search shows its Suggestions: the four apps that notified most recently (ADR 0007). A user asked through Feedback to hide that row. Some people open Search only to type, and to them the row is four icons to look past each time; others would rather not have recent apps on show when Search opens over the lock screen. *Settings → Search → Suggestions* turns it off. It's on unless turned off, new installs included, so nobody's Search changes until they choose.

With it off, nothing takes the row's place. Search opens with the field alone at the bottom over the backdrop, the same as it already looks before any app has notified, so there's no second empty layout to keep. The switch covers Search wherever it opens: the Panel's and lock-screen view's pull-down, the edge handle, the tile, the widget and the app shortcut. The widget itself has no Suggestions in it, so it doesn't change.

Chronotif keeps noting when each app last notified with the switch off. The lock-screen shortcut and edge-handle app pickers suggest from the same record, and turning Suggestions back on shows the current apps at once rather than an empty row. The record holds only app ids and times, a few apps long, and never leaves the phone.

## Considered Options

- **Something else in the row's place, such as the most used or pinned apps.** Rejected: the request was for less on screen, and any other list needs its own rule and, for most-used, Android's usage-access permission (ADR 0007 chose to need none).
- **Stopping the record while the switch is off.** Rejected: the pickers would lose their suggestions too, for a record that already never leaves the phone.
- **Off for new installs.** Rejected: the row is how a new user sees that Search opens apps before they've typed anything, and the person who asked wanted a choice, not a new default.
- **A choice of how many apps (0 to 4).** Rejected: one more control for a row people either use or don't; a switch answers the request.

## Consequences

- The switch is a setting like the other Search switches, so it goes into Android's backup once settings are backed up (ADR 0030).
- Usage data reports it as `set_search_suggestions`.
- The Tutorial's Search part doesn't change: its app step has the user type a name, which works with the switch either way.
