# Each app has a level, and a pinned card stays in Priority

Users asked for some apps' notifications to "stay on top". Their important cards (a bank's code, a work chat) were pushed down by noisier apps while still New, and a glance at the Panel counted as a check and moved them to Earlier before anything was done about them. Others asked the reverse: to quiet a noisy app, or to leave it out of Chronotif altogether. Time order is the product, so priority must not reorder a section. We chose a separate section, Priority, between Media players and New, in the same way calls and Media players already sit above New. Every section still runs newest first.

## The decision

- Every app has one **App level**: Priority, Normal (the default), Quiet or Excluded. Each channel Chronotif has seen follows its app until given a level of its own. A conversation's own channel counts as the channel it was split from.
- **Priority** holds Priority apps' cards and Pinned cards newest first, with App stacks under the same 30-minute neighbour rule as Earlier (ADR 0004). A check doesn't move a card out of it. Priority has no Clear for the whole section.
- A Priority app's card leaves Priority once it is opened from Chronotif (tapped, a button used, or replied to), cleared, or older than the **Priority time limit** (4 hours, 24 hours by default, 3 days or Never), counted from its arrival. For a conversation the split falls at the last time it was opened, not at the last check.
- A **Pinned card** stays in Priority whatever its app's level, for the length picked when pinning: until unpinned (the default), 1 hour, or until midnight. Pinning a conversation pins the whole chat: every message, new ones included, sits in Priority. Clearing a pinned card clears the notification and the pin with it, and a snoozed one comes back pinned. When a pin ends, the card goes where its app's level puts it.
- A **Quiet app**'s cards never count as New: they go to Earlier at their own time and never bring up the lock-screen view. Chronotif can't silence another app, so its sound and vibration stay Android's.
- An **Excluded app**'s notifications, calls and Media players included, never show in Chronotif (ADR 0032).
- What a card announces (the edge handle's count, the tile, waking the lock-screen view) follows its app's level: a Priority or Normal card announces its arrival once, a Quiet one never does, pinned or not.
- When a level changes, nothing already checked comes back up. Going Quiet or Excluded, or leaving Priority, counts as a check of that app's cards. Leaving Excluded doesn't: excluding hid the cards without them being seen, so they come back New if they arrived since the last check.
- On the lock screen the Pile stays a single Pile, with Priority first, so its top card is a Priority card whenever there is one.
- Levels are set under *Settings → Panel → App levels*, which lists every launchable app and, per app, the channels Chronotif has seen. A card's Preview offers *Pin* and *App level*, for the app or the card's channel, and asks to unlock first on the lock screen. An Excluded app can only be brought back from Settings.

## Considered Options

- **Priority cards first inside New**: no new section, but New would stop being newest first, the one rule every section keeps.
- **Only mark Priority cards with an accent**: keeps strict order, but the card still gets buried, which is what users complained about.
- **Priority cards whole above the Pile, like a Media player**: more visible on the lock screen, but a few of them would push the Pile off the screen.
- **Priority apps' cards stay until unpinned one by one**: a bank's promos would have to be dismissed by hand; the time limit keeps Priority from growing for ever, while a pin is the deliberate, lasting choice for one card.
- **A pinned card can't be swiped away**: the one card the user cares about would be the only one ignoring the swipe everyone knows.
- **Excluded as a separate list beside the levels**: two settings that can contradict each other (an Excluded Priority app).

## Consequences

- Levels and the Priority time limit are settings and go into Android's backup (ADR 0030), which lists the apps a user made Priority, Quiet or Excluded. Pins, the seen channels and open times stay on the phone, so a restored channel's row reappears once it posts again.
- Usage data gains counts only, never which apps or cards (ADR 0016).
- The Tutorial's Notifications part has a step each for making a sample app Priority, making one Quiet, and pinning a card; none changes anything outside the tutorial. The website demo shows a Priority app, a Quiet app and a pinned card.
