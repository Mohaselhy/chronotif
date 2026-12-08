# Stage 13A — integrated candidate (not yet validated)
Base: upstream v0.3.4 (e64c966dcf72c954d4777bb0db4a0b39a0b1a462)
Protected reference: stage12e-backup (c2278fe4e50a9834720a153138b3d34faf2ad43e)
Common ancestor: 4afab4daf339e93bd107a6476309e8d75269cf95

41 custom files without upstream changes carried forward byte-for-byte, including custom tests, lock policy, updater, custom release workflow, geometry and floating card classes. The following 10 overlapping files have now been reconciled with upstream; automated tests and device validation remain:
- app/build.gradle.kts
- app/src/main/AndroidManifest.xml
- app/src/main/java/app/chronotif/Prefs.kt
- app/src/main/java/app/chronotif/ui/CardView.kt
- app/src/main/java/app/chronotif/ui/LockActivity.kt
- app/src/main/java/app/chronotif/ui/NotifList.kt
- app/src/main/java/app/chronotif/ui/SetupActivity.kt
- app/src/main/res/values/strings.xml
- app/src/main/res/xml/settings_search.xml
- app/src/main/res/xml/status_bar_swipe.xml

Preserve original keyguard and fingerprint, notification privacy and authentication, local actions, dismissal and opening behavior, card shapes/colors including Samsung preset, animations and nested scrolling, foreground exclusions, app.chronotif.custom ID, local signing and existing preferences. Keep upstream changes where compatible; retain false window-content retrieval. No reintroduction of failed 12A–12D shade experiments. Verify release signing/version and all tests before a device trial. Compare scrolling on device; do not assume the new upstream automatically fixes floating overlay performance. Do not merge into backup or main without approval.

Integration decisions: keep custom sync-dismiss opt-in; apply upstream empty-conversation clearing to the original panel only. Keep custom floating renderer while adopting upstream appearance in the regular panel. Put floating appearance in Appearance → Cards and floating lock controls in Lock screen → General. Keep accessibility content retrieval disabled. Version 0.3.4-custom-stage13a (+72) with custom package and telemetry disabled. Verify launcher and panel activities retained and obsolete AppLevelsActivity manifest entry removed. All 51 previously changed paths are represented; this is a file-level check, not a proof of complete feature parity.
