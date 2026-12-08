# Sleep locks through the accessibility service when it's on

Supersedes ADR 0014 in part: for the edge handle's Sleep.

ADR 0014 has Sleep black out the screen and wait for Android's shortest screen timeout, because the accessibility service's lock action would make Chronotif ask for an accessibility service that banking apps refuse to run beside. A user on an Alcatel V3 Ultra (TCL 50 Pro) reported that after Sleep from the edge handle the fingerprint sensor didn't unlock the phone until a button press. A timed-out screen isn't locked yet: the phone locks later, by its own *Lock after screen timeout* setting, and on TCL's software the sensor isn't listening by then. The power button locks at once, and its sensor works.

So when the status-bar swipe's service is already on, Sleep uses its lock action, which does what the power button does. Nobody is asked for anything new: the service is on only for someone who chose the status-bar swipe. Without it, Sleep stays as ADR 0014 has it. Double-tap to sleep on the lock-screen view is unchanged, since the phone is already locked there.

## Considered Options

- **Keep the black screen for everyone**: one behaviour, but Sleep leaves some phones locked out of their fingerprint sensor.
- **Ask for the service for Sleep too**: a real lock for everyone, but it brings back the banking-app conflict ADR 0014 avoided.
- **Device admin's `lockNow()`**: rejected in ADR 0014; Android then asks for the PIN on every unlock.

## Consequences

- With the service on, Sleep turns the screen off at once and the phone is locked straight away, ignoring *Lock after screen timeout*, as a power press does. A tap no longer brings the app back.
- The service now has two jobs: the status-bar swipe and this lock. It still subscribes to no events and reads no window content.
