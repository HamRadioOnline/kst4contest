# Implementation tasks

- [x] T1: Add independent profile/configuration model and backwards-compatible operator-profile persistence; curated editable target templates.
- [x] T2: Implement UI-free TCP/Telnet transport, bounded parser/transcript, connection lifecycle and serialized explicit spot submission.
- [x] T3: Connect transport to `ChatController` ONLINE lifecycle; keep local spot paths independent; validated external forwarding with slow-client isolation.
- [x] T4: Add Compose settings, profile management, manual spot action and read-only Telnet monitor with localized labels and status (UI interaction verification remains in T7).
- [x] T4a: Integrate the DXC status chip, resizable monitor, shared free/self/selected-station spot editor and explicit known-QRG selection; update the affected manuals and project context.
- [x] T4b: Separate authentication from posting permission, confirm posting only on matching echo for the current connection, and exclude user-generated traffic from credential and permission handling.
- [x] T5: Exercise synthetic login with/without password, refusal, fragmented prompts, RX/TX, confirmation/rejection, feedback timeout, framing, external/local isolation, multiple loggers, high load, shutdown and legacy configurations.
- [x] T6: Verify publicly listed candidate availability without login or spot commands; document any environmental limitation and avoid promising authorization.
- [x] T7: Focused and broad Gradle tests/static-analysis reports, targeted DE/EN manual, changelog, website/context impact check and report remaining risks.

## Implementation checkpoint

- The Core transport, settings, controller integration, independent logger writers, and DE/EN Compose UI are implemented. The existing operator-profile XML round-trip and station-copy classification cover the new operator-specific setting. Station-setting transfer does not copy external credentials.
- Automated loopback coverage includes explicit passwordless and password-based login, fragmented prompts, Telnet option refusal, rejected credentials and posts, non-persistence of session-only passwords, matching spot echo, ON4KST and network reconnect without replay, forwarding switch, high-rate reception, and bounded password-redacted transcript. Existing local framing and multiple logger tests remain in place.
- A deterministic blocked-writer test verifies bounded per-logger backpressure and uninterrupted delivery to a healthy loopback logger; a two-logger integration test verifies original external payloads and no upstream replay of incoming or locally generated spots. Additional tests cover untrusted spot and announcement text, login-only password prompts, permission confirmation/reset, explicit registration restrictions, and unconfirmed feedback without automatic retransmission.
- The operator confirmed reception from a real external cluster (node not documented). On 27 December 2026 at 03:01 CET, all 13 supplied candidate endpoints, including EI7SDX, accepted a TCP connection from the operator's network. The earlier DNS failure was specific to the agent environment. No login or spot commands were sent during the reachability test; neither login nor posting permission was verified.
- In the broad Windows test run, three package-type resolver tests (Flatpak/AppImage path handling) and the OpenSSL signature fixture failed identically when compiled and executed from the unchanged baseline sources. They are outside AP1. Jacoco was disabled locally because its agent was unavailable in the offline cache; the normal project configuration is unchanged.
- The 27 December 2026 follow-up broad run executed 1,084 Core tests (four baseline failures, six skipped) and 1,452 Desktop tests (no failures, two skipped). The focused Core run including the final feedback-timeout test and the focused Desktop run succeeded.
- PMD and SpotBugs were run on the operator's machine with the normal Gradle wrapper; both XML reports were reviewed. The operator confirmed that the AP1 receive path and UI follow-up work. The final posting-permission display and an intentional, legitimate self-spot by G1YBB remain a post-integration field test. Do not generate any public test spots automatically.

## AP1 verification (27 December 2026)

### TCP reachability

All 13 candidate endpoints accepted TCP connections. This is a point-in-time reachability check, not a guarantee of continued availability, login, registration or posting permission.

| Node | Endpoint | TCP connection |
|---|---|---|
| DA0BCC-7 | `dx.da0bcc.de:7300` | Reachable |
| DA6IT-2 | `dxcluster.afu-tools.de:7301` | Reachable |
| DB0LJ-6 | `dx.hamnet.network:7300` | Reachable |
| DH8WR-1 | `ccc.dh8wr.com:8000` | Reachable |
| DH8WR-2 | `dxs.dh8wr.com:7300` | Reachable |
| G1FEF-2 | `dxc.hamserve.uk:7300` | Reachable |
| GB7DJK | `gb7djk.dxcluster.net:7300` | Reachable |
| GB7DXG-1 | `gb7dxg-1.lebs.org.uk:7300` | Reachable |
| GB7RAU | `gb7rau.g7rau.co.uk:7374` | Reachable |
| EA2CW-1 | `cluster.gautxori.com:7300` | Reachable |
| EA2CW-2 | `cluster.gautxori.com:7373` | Reachable |
| HA8TKS-9 | `dxcluster.ha8tks.hu:7373` | Reachable |
| EI7SDX | `shandx.ath.cx:5000` | Reachable |

### Automated tests and analysis

| Check | Result |
|---|---|
| Focused Core tests, including the final feedback-timeout test | 47 passed |
| Focused Desktop tests | 87 passed |
| Broad Core tests before the final feedback-timeout test | 1,074 passed, 4 unchanged baseline failures, 6 skipped (1,084 total) |
| Broad Desktop tests | 1,450 passed, 0 failed, 2 skipped (1,452 total) |
| `git diff --check` after applying the validation patch | Passed |
| `pmdMain spotbugsMain` on the operator's machine | Gradle build successful; findings are reported, not build gates |

The static analysis reports cover the complete project, not just AP1. Counts from the XML reports:

| Module | PMD violations | SpotBugs findings |
|---|---:|---:|
| Core | 13,759 | 455 |
| Desktop | 1,734 | 578 |
| i18n-generator | No Java report | 15 |

The AP1-specific review did not identify a release-blocking finding. The stale-thread-write findings in the external session concern parser state confined to the session thread. The socket resource is covered by try-with-resources and explicit shutdown. The reviewed Compose nullability findings refer to the generated `$composer` parameter or `Composer.rememberedValue()`. Remaining findings include complexity, style, reported representation exposure and generated Compose bytecode; this is not a finding-free result or a full baseline differential audit. No unrelated cleanup or analyzer suppression is part of AP1.

The affected DE/EN manuals, changelogs, website feature description and project context were reviewed and updated as part of AP1. EI7SDX's TCP reachability is confirmed; its login and posting permission remain unverified.

### Completion and remaining field test

T1 through T7 are complete for integration. The final live posting-permission display and a legitimate self-spot during G1YBB's normal radio operation remain a field test of the next test version, not an automated public spot and not evidence of authorization at every node. Merge is conditional on successful PR CI. No release, tag or deployment is included in AP1 completion.
