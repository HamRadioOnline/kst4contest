# Built-in DX Cluster Server

> 🇬🇧 You are reading the English version | 🇩🇪 [Deutsche Version](de-DX-Cluster-Server)

Since version 1.23, KST4Contest has included a local DX Cluster server. It forwards detected directional opportunities and their frequencies to the DX Cluster client of a logging programme.

The idea came from OM0AAO, Viliam Petrik. Thank you!

## Optional external DX Cluster client (AP1)

The local server remains the logger connection. The **Notification** settings tab also offers an optional external DX Cluster client. Each operator can configure several targets with a host, TCP port, login callsign and optional password. One target is active at a time. The supplied server suggestions do not guarantee reachability or posting permission; some nodes require separate registration. TCP reachability of EI7SDX at `shandx.ath.cx:5000` was confirmed on 27 December 2026; login and posting permission remain unverified.

The external connection is established only while ON4KST is logged in. When enabled, the **DXC** chip alongside the other status indicators shows the connection state. Click it to open the resizable Telnet monitor with connection details, RX/TX history in UTC and controls for copying, clearing and following the history. Long lines do not wrap; copying retains the full timestamps.

An accepted login does not necessarily permit posting. Until the node indicates a restriction or confirms an explicitly submitted spot by echoing it, posting rights are unverified. If a node indicates receive-only access or required registration, posting is disabled but received spots continue to be forwarded. A confirmed spot establishes feedback for that connection only; after reconnecting, posting rights are unverified again. KST4Contest does not publish test spots to determine permissions.

The monitor provides **Post DX spot** and **Self-spot**, both of which open the same spot editor. Self-spot inserts the operator's callsign and offers the known own QRGs. A unique QRG is preselected; two different SO2R QRGs require a deliberate selection. **DXC spot** in the selected station's **Look up and show** group opens the editor for that station, with its current explicit QRG or most recently known QRG preselected and the other known QRGs (the latest per band) available to select. The callsign, full frequency in MHz and comment can be edited manually. Without a known unambiguous QRG, the frequency field remains empty. Spot actions are disabled when posting is unavailable. Only **Send public spot** submits it. A cluster echo confirms feedback from the connected node, not distribution across the entire cluster network.

When forwarding is enabled, received realtime spots are passed to connected loggers without altering their content apart from transport framing. The logger decides which spots are relevant. Automatically generated and existing local manual KST4Contest spots are never submitted to the public network.

Telnet transmits credentials without encryption. Enter the cluster password separately; it may be identical to the ON4KST password. It is persisted unencrypted in the operator's `preferences.xml` only if remembering it is enabled. The bounded Telnet transcript is held in memory and masks passwords, while displaying server registration and error messages.

---

## Why Use a Local DX Cluster Server?

Finding an interesting frequency in the chat is only the first step. During a contest, that information needs to reach the place where it can be used immediately: the logging programme and its bandmap.

KST4Contest therefore combines two pieces of information it already has:

1. A directed chat message can indicate the approximate direction in which the sending station may be pointing its antenna.
2. A frequency for that station may be known from the same message or an earlier one.

When both pieces fit, KST4Contest creates a local DX Cluster spot. The logger can display it in its bandmap and, depending on its own configuration, tune the transceiver to the frequency when the spot is clicked.

In practical terms, the operator does not have to find the information in the chat, read it, remember it and enter it again in the logger. These small interruptions consume a surprising amount of attention during a contest.

---

## Automatic Spots from Directional Opportunities

Assume that station A sends a directed message to station B. KST4Contest uses the direction from A to B as an approximation of the current antenna direction of station A. It then checks whether the local station lies inside the assumed antenna corridor as seen from A.

Two directions are compared:

- the direction from station A to station B;
- the direction from station A to the local station.

The **Antenna Beamwidth** configured under the Station settings is the complete angle. Half of that value is applied on either side of the direction A → B. A setting of `70°` therefore produces a corridor of `±35°`.

ON4KST does not supply antenna data for the remote station. KST4Contest therefore also uses the locally configured beamwidth as an approximation for station A. This is not a measurement of the station's actual antenna direction. It is a deliberately simple geometrical assumption.

![Geometry of the assumed antenna corridors for directed messages](directional_opportunity_geometry.png)

![Detected directional opportunity highlighted in green and bold in the user list](direction_opportunity_highlight.png)

An automatic DX Cluster spot is created only when all of the following conditions are met:

1. A directed message between two other stations has been detected.
2. Valid locators are known for the sender and receiver.
3. The sender is within the configured **Default Maximum QRB** from the local station.
4. The local station lies inside the assumed antenna corridor as seen from the sender.
5. A usable frequency is known for the sender or detected in the current message.
6. The sender has not yet been worked on the band of the detected frequency. When no per-band worked state exists, for example from the Simplelogfile, the global worked state counts.
7. The local DX Cluster server is enabled.

When these conditions are met, the spot is created while the message is processed. The green directional highlight shown in parallel remains visible for five minutes and may be extended or removed by later messages.

The calculation does not consider terrain, current propagation or the station's actual operating intention. It identifies a plausible opportunity. The full derivation and a numerical example are available under [Directional Opportunities from Directed Messages](en-Features#directional-opportunities-from-directed-messages).

---

## Manual Spot for the Selected Map Station

A spot can also be triggered deliberately. Select a station on the station map and use **Trigger cluster spot** in the detail panel.

This manual action does not require a previously detected directed message. The maximum QRB and antenna beamwidth also do not decide whether the spot is sent. It requires:

- the local DX Cluster server to be enabled;
- at least one connected DX Cluster client; and
- a usable QRG for the selected map station.

This lets the operator send an already selected station to the bandmap even when the conditions for an automatic directional spot are not present. Map operation is described under [Station Map](en-User-Interface#station-map).

![Station map with detail panel for triggering a manual cluster spot](station_map_path_analysis.png)

Both automatic and manual spots are sent only to clients connected to KST4Contest. They are not forwarded to a public Internet cluster.

---

## Which Frequency Is Used?

A DX Cluster spot needs an unambiguous frequency. KST4Contest uses the same QRG detection as the user list and the other band-related functions.

Complete frequencies determine their band directly:

```text
144.205
432,088
1296.338
10368.100
```

Relative values contain only the frequency part within a band:

```text
.205
,205
qrg 205
freq is 205
on 205
205 MHz
```

A bare three-digit number such as `205` is not evaluated without frequency-related context. The same applies to `599`, `144` or text such as `worked 210 stations`. This prevents signal reports, band names or QSO totals from being stored as plausible-looking frequencies and later sent to the logger.

For a relative QRG, KST4Contest determines the band in this order:

1. It checks whether a suitable band context has been detected for the same sender during the previous 30 minutes.
2. If several current bands are known, it uses the most recently updated plausible context.
3. Only when no suitable station context exists does it use the band selected under **Fallback band for relative QRG detection**.

Example:

```text
Global fallback: 144 MHz
Most recent complete QRG for the station: 432.088 MHz
New chat value from the same station: .100
Detected QRG: 432.100 MHz
DX Cluster frequency: 432100.0 kHz
```

Without the current 432 MHz context, the same value would use the global fallback and become `144.100 MHz`.

QRG detection runs before the direction and spot checks. If a station mentions its frequency for the first time in the directed message which also triggers a directional opportunity, the resulting spot can already contain that frequency. A newly detected QRG replaces an older value for the station.

The fallback band is a global QRG-detection setting. Its effect is not limited to the DX Cluster server. Configuration, supported bands and related behaviour are described under [Fallback Band for Relative QRG Detection](en-Configuration#fallback-band-for-relative-qrg-detection).

---

## Setting Up KST4Contest

Open the **Notification** tab in Preferences.

![Notification settings and local DX Cluster server](client_settings_window_notification.png)

Configure the following:

1. Enable **Enable the local DX Cluster server …**.
2. Enter a free **TCP port**. The default is `8000`.
3. Select the appropriate band under **Fallback band for relative QRG detection**.
4. Enter a **Spotter callsign**.

The spotter callsign should preferably differ from the contest callsign. Some loggers filter spots which appear to originate from the local station or handle them differently. Using the same callsign is not prohibited by KST4Contest, but it may make a correctly generated spot invisible in the bandmap.

Changes to the enabled state and TCP port take effect immediately while KST4Contest is connected to the chat. Changing the port disconnects existing DX Cluster clients; the logger must reconnect to the new port.

Use **Save Settings** to store the settings permanently in `preferences.xml`.

---

## Setting Up the Logging Programme

Configure the logging programme as a DX Cluster client connected to KST4Contest.

| Setting | KST4Contest and logger on the same computer | Logger on another computer |
|---|---|---|
| Host | `127.0.0.1` | IP address of the KST4Contest computer |
| Port | TCP port configured in KST4Contest | TCP port configured in KST4Contest |
| Login | Any callsign, if the logger requires one | Any callsign, if the logger requires one |
| Password | Not required | Not required |

KST4Contest does not use the login sent by the logger for authentication. The connection is intended for the local computer or a trusted station network.

If the logger runs on another computer, its TCP connection must be allowed through the local firewall on the KST4Contest computer. Do not expose the port directly to the Internet without additional protection.

Several DX Cluster clients can be connected at the same time. Every generated spot is sent to all clients which are currently connected.

---

## Testing the Connection

The **Send test spot** button creates the following test entry:

```text
Spotted callsign: DO5AMF
Comment: DXC test: You donated $100!
Frequency: .300 on the configured fallback band
```

With `144 MHz` selected as the fallback band, the spot therefore appears at approximately `144.300 MHz`.

The comment is a deliberately retained Easter egg. It only makes the test spot easy to recognise in the logger. No donation or other external action is triggered.

Three conditions must be met before running the test:

1. KST4Contest is connected to the ON4KST chat.
2. The local DX Cluster server is enabled.
3. The logging programme's DX Cluster client is connected to KST4Contest.

If no client is connected, KST4Contest displays a corresponding message. A successful test therefore confirms that at least one connected client received the generated spot.

---

## Content of a Generated Spot

A spot contains:

- the configured spotter callsign;
- the normalised frequency;
- the complete visible callsign of the detected or selected station;
- the locator; and
- the current UTC time.

The payload line uses a fixed, DXSpider-compatible 75-character format. The DX callsign starts in column 27, the comment field is exactly 30 characters wide and the UTC time starts in column 71. Short comments are padded with spaces; longer ones are deliberately limited to 30 characters. Different spotter-callsign lengths and frequencies up to 24 GHz do not move the following fields.

KST4Contest does not truncate the complete DX callsign. If it exceeds twelve characters, the spot is rejected in a controlled manner and the reason is logged.

For automatically generated directional spots, KST4Contest can add up to two current AirScout entries to the comment. Missing AirScout data does not prevent the spot from being sent. A spot triggered manually from the station map uses the selected station's locator without this optional addition.

An automatic comment with AirScout information may look like this:

```text
JO51HK AP 1m/100%;4m/75%
```

![Separate monitor window for local DX Cluster traffic and directed messages](cluster_qso_monitor.png)

---

## If No Spot Appears

### The Test Spot Does Not Reach the Logger

Check:

- Is KST4Contest connected to the chat?
- Is the local DX Cluster server enabled?
- Does the logger use the same TCP port?
- Does the logger use `127.0.0.1` when both programmes run locally?
- Is a firewall blocking the connection?
- Is the DX Cluster window or bandmap enabled in the logger?

### The Test Works, but Automatic Spots Are Missing

The TCP connection is then working in principle. At least one condition for the relevant chat situation was probably not met:

- no directed message between two other stations;
- missing locator;
- sender outside the maximum QRB;
- direction outside the configured beamwidth;
- no detected frequency.

KST4Contest deliberately does not send every frequency it finds to the logger. Otherwise, a feature intended to reduce distraction would quickly become a local spot generator with rather too much enthusiasm.

### A Manually Triggered Spot Is Missing

Check that a station is selected on the map and that it has a usable QRG. The local server must be enabled and at least one client must be connected. Directional-message geometry, maximum QRB and beamwidth are not prerequisites for the manual action.

### The Spot Appears on the Wrong Band

First check which frequencies were detected for the station during the previous 30 minutes. For a relative value, this station context takes priority over the global fallback.

If no current station context exists, check **Fallback band for relative QRG detection**. The fallback is used only when the band cannot be determined from a complete frequency or the sender's current context.

### The Logger Runs in Its Own Sandbox

A logging programme started as a Flatpak, or through a Wine environment such as Bottles, uses the network permissions of that sandbox. If the sandbox does not share the host network, `127.0.0.1` inside it is not the `127.0.0.1` on which KST4Contest is listening, and the connection is refused even though KST4Contest reports the port correctly.

For a Flatpak logger, check its permission with:

```bash
flatpak info --show-permissions <application id>
```

The `[Context]` section has to contain `shared=network`. It can be granted with:

```bash
flatpak override --user --share=network <application id>
```

The same applies when KST4Contest itself runs as a Flatpak. Its published manifest already contains `--share=network`, so a listening port is reachable from the host and from other applications on the same computer.

### The Logger Hides the Spot

Try a spotter callsign which differs from the contest callsign. Depending on the logger, spots from the local callsign may be filtered or handled specially. KST4Contest itself does not require the two callsigns to differ.

---

## Tested Logging Programmes

The interface has been used with:

- UCXLog
- N1MM+
- Minos

Other loggers may work if they support a normal TCP connection to a DX Cluster server and accept conventional `DX de ...` spot lines.

Related reference pages:

- [User Interface](en-User-Interface)
- [Features](en-Features)
- [Configuration](en-Configuration)
