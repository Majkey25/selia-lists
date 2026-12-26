# SeliaLists 1.1 reader checks

The reference revision is [586fc4b](https://github.com/Majkey25/selia-lists/commit/586fc4bfa84b181542fd2f5ac9dea1a8980cf73b). The rehearsal flow needs quick turns and a way to bring in paper scores. [forScore](https://forscore.co/) and [Newzik](https://support.newzik.com/en/support/solutions/articles/77000138481-scanning-sheet-music) informed those priorities. The web reader uses a single next-page canvas and converts selected pictures locally. It does not require an account.

## Android navigation

A paired JDK 17 benchmark compared synthetic loaded reader states on the same host. It used a single active processor, tier 1 compilation, three warm-up rounds and nine timed batches. The table shows median microseconds and allocated bytes per operation. The resulting reader positions matched.

| Workload | Operations per batch | Before, µs | After, µs | Before, bytes | After, bytes |
| --- | ---: | ---: | ---: | ---: | ---: |
| Page turn, 100 scores and entries | 1,000 | 30.73 | 2.15 | 14,056 | 1,712 |
| Page turn, 2,000 scores and 10,000 entries | 100 | 1,413.41 | 22.21 | 411,544 | 9,312 |
| Switch score in the large setlist | 100 | 1,436.23 | 19.27 | 411,556 | 9,308 |
| Apply 32 position updates in the large library | 100 | 3,918.03 | 79.25 | 407,880 | 15,616 |

The benchmark excludes PDF rendering, UI, state delivery, file access and JSON encoding. It does not measure phone latency. The regression tests check repeated songs, stale entries and position updates.

## Web page turns

Serve the previous and current builds over loopback. In a fresh Chromium context, open the same ten-page synthetic PDF with ten empty staves on each page. Wait 175 ms between turns. Measure from the Next click until the counter shows the requested page and the close button is enabled. Sample pending changes on animation frames.

| Viewport | Before, median of nine turns | After, median of nine turns |
| --- | ---: | ---: |
| 390 × 844 | 33.8 ms | 1.7 ms |
| 820 × 1,180 | 31.2 ms | 2.0 ms |
| 1,440 × 900 | 29.8 ms | 2.3 ms |

These measurements include frame sampling and allow the reader to prepare a page. They do not measure screen presentation. WebKit also completed all nine turns at each width. Timing varied under concurrent builds, so do not extrapolate these figures to a phone or a complex score. See [the web test procedure](../web/README.md) for the automated flow. A physical iPhone or iPad is still needed to check the native camera picker, Files prompts and home-screen installation.
