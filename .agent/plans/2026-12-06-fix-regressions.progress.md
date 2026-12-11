# Ledger — plan: 2026-12-06-fix-regressions.md
2026-12-06 22:23 T1.1: complete (seams + fakes; smoke test 1/1 green; 6d6ce71)
2026-12-06 22:24 T1.2: complete (R2 tests red at 80 calls, green after dropping take(limit); 3/3; ea5e9b5)
2026-12-06 22:24 T1.3: complete (2 R3 tests red on 45-day stamp, green after dropping the 30-day filter; 7/7; 22313f9)
2026-12-06 22:25 T1.4: complete (3 R4 tests red, green after homePart/continue-throw/dedup; R4/R6 guards each caught a deliberate mutation; 15/15; da0583d)
2026-12-06 22:27 T1.5: complete (R1/R5/R8 tests; each caught a deliberate mutation; 24/24; 57e3370)
2026-12-06 22:28 T1.6: BLOCKED — TV deploy: adb connect 192.168.1.106:41755 fails (device 'offline', no mDNS service; TV asleep or needs re-pairing). Tests 24/24 (debug+release), assembleRelease OK, pushed. Remaining: scripts/tv.sh deploy + logcat check of continue:/wishlist: lines
2026-12-06 22:31 T1.6: minor (deferred): Home focus when the last wishlist card is removed and the row disappears — unverified without a device
2026-12-06 22:31 finished: pushed main@f03d98a — parked: TV deploy pending (adb offline), no release
