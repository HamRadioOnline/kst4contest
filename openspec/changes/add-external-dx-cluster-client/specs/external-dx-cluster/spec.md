# External DXCluster

## ADDED Requirements

### Requirement: Optional external cluster profiles
The application SHALL support multiple editable operator-specific connection profiles, with at most one active external connection. Existing configurations SHALL default to disabled. The login callsign and optional password SHALL be independent of ON4KST credentials; equal passwords SHALL be accepted. A profile password SHALL only be persisted if the operator chooses to remember it.

#### Scenario: An existing configuration is loaded
- **WHEN** no external DXCluster configuration exists
- **THEN** the feature remains disabled and the local DXCluster server behaves unchanged.

#### Scenario: A profile is selected
- **WHEN** the operator enables a valid profile and ON4KST reaches ONLINE
- **THEN** the client connects only to the selected host and port.

### Requirement: Connection lifecycle and registration awareness
The client SHALL support login with and without a password, fragmented prompts, TCP/Telnet framing, explicit login refusal and network reconnect under the ON4KST session. The UI SHALL distinguish connection, login, permission unknown, receive-only, and rejection where supported by the server's response, without guessing unknown capabilities.

#### Scenario: Posting permission is not advertised
- **WHEN** a node accepts the login or begins delivering spots but does not state its posting policy
- **THEN** posting permission remains unknown; the operator can deliberately submit a real spot, but the client never probes by publishing a test spot.
- **AND** only a matching echo of the explicit submission confirms posting on the current connection; reconnecting resets that confirmation.

#### Scenario: User-generated text resembles a server response
- **WHEN** a spot, announcement or other recognized traffic line contains words such as `password`, `read-only` or `not registered`
- **THEN** the line is treated as traffic, not as an authentication or permission response. Credentials are only sent in response to a login-phase password prompt after submitting the login callsign.
- **AND** a genuine restriction response disables posting without interrupting valid incoming spots.

#### Scenario: ON4KST reconnects
- **WHEN** ON4KST leaves ONLINE and later returns to ONLINE
- **THEN** the old cluster connection and pending actions are stopped and the enabled profile is connected again only after ONLINE.

#### Scenario: Credentials are required or refused
- **WHEN** a node asks for a missing password or rejects the login
- **THEN** the reason is visible and repeated unsuccessful login attempts are not made automatically.

### Requirement: Explicit external spots
The application SHALL offer an independently accessible manual public spot action for own or other callsigns. Frequency input is in MHz, serialized in kHz with the decimal point. The operator may use the own station callsign and select the known own QRG; ambiguous main/secondary frequencies SHALL not be silently selected. A spot SHALL be transmitted only on explicit operator action, never automatically repeated, and acknowledged only on clear matching response. Rejection or unconfirmed transmission is indicated.

#### Scenario: Operator opens the spot editor
- **WHEN** the operator selects `Post DX spot` or `Self-spot` in the external cluster monitor, or `DXC spot` in the selected station's `Look up and show` group
- **THEN** the same editor opens with editable callsign, frequency in MHz and comment; a free spot starts without a target, a self-spot offers the own explicit QRGs, and a selected-station spot offers the current explicit QRG followed by the latest known QRG per band, ordered by recency.
- **AND** a unique own QRG or the preferred selected-station QRG is preselected, but ambiguous own QRGs and unknown QRGs require manual selection or entry. No frequency is inferred from band hints.
- **AND** spot actions are disabled when submission is unavailable.

#### Scenario: User posts a self-spot
- **WHEN** the operator intentionally submits an eligible callsign, frequency and comment to the connected node
- **THEN** exactly one `DX <kHz> <callsign> <comment>` command is transmitted under the active login.

#### Scenario: Server status is uncertain
- **WHEN** a server does not return an identifiable confirmation
- **THEN** the client does not claim delivery to the international network or automatically resend.

### Requirement: External spot forwarding and isolation
The application SHALL forward valid realtime DX spot lines to all healthy connected local loggers if forwarding is enabled. It SHALL preserve the external spotter, callsign, frequency, comment, time and supported extended fields, without Worked, band, QRB or direction filters. Server prompts, malformed lines, status and registration text SHALL not be forwarded. Locally generated, map, test and RUN-QRG spots SHALL remain local. Received spots SHALL never be re-submitted externally. A slow logger SHALL not block chat reception, UI or healthy logger connections.

#### Scenario: Multiple local loggers receive a spot
- **WHEN** an external realtime spot is received and local forwarding is enabled
- **THEN** healthy local clients receive the same complete payload and a slow client cannot cause unbounded buffering or block the external receiver.

### Requirement: Bounded diagnostic monitor
The UI SHALL display an optional read-only Telnet monitor containing timestamped RX, TX and connection events, including unrecognized server messages. The buffer SHALL be bounded, selectable/copyable, clearable, and support following the latest entry. Passwords and potential password echoes SHALL be redacted before storage. No diagnostic file or public test spot is produced.

#### Scenario: Operator checks external cluster status
- **WHEN** the external client is enabled
- **THEN** a compact interactive `DXC` chip in the existing status bar indicates the connection state, and clicking it opens a wide resizable monitor with connection details, posting actions and a horizontally and vertically scrollable monospaced transcript without line wrapping.
- **AND** the display uses compact UTC timestamps while copying retains the complete redacted timestamped transcript.

### Requirement: Reachability and compatibility
The application SHALL provide editable node candidates from verified directory/operator data. An advertised reachable node SHALL NOT imply registration, self-spot or post permission. Automated verification SHALL use loopback fixtures, never send real-world test spots, and retain all existing local-server format and lifecycle tests.
