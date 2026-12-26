package kst4contest.controller;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import kst4contest.model.ThreadStateMessage;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import kst4contest.model.ChatMember;

/** One profile's shared logger socket, supervised independently of ON4KST. */
public class ReadUDPbyUCXMessageThread extends Thread {
	private static final Logger LOG = Logger.getLogger(ReadUDPbyUCXMessageThread.class.getName());
	private static final int BUFFER = 1024 * 1024;
	private static final int BATCH = 64;
	private final ArrayBlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(8192);
	private final ChatController client;
	private final int udpPortNr;
	private final ThreadStatusCallback callBackToController;
	private final String ThreadNickName = "UDP-Log msg";
	private volatile DatagramSocket socket;
	private volatile boolean stopping;
	private volatile boolean inputClosed;
	private volatile long received, processed, dropped, invalid, saved, failed;
	private volatile long withLocator, withoutLocator, locatorConflicts;
	private volatile long lastRx, lastQso, busySince;
	private volatile int highWater;
	private volatile int restarts;
	private volatile boolean ready;
	boolean ready() { return ready; }
	private final List<ExternalLoggedQso> pending = new ArrayList<>();
	private boolean collecting;
	private Boolean logEnabled;
	private Boolean radioEnabled;

	/** Freeze the applied settings while a previous profile or port drains. */
	void configure(boolean log, boolean radio) {
		logEnabled = log;
		radioEnabled = radio;
	}


	public ReadUDPbyUCXMessageThread(int localPort, ChatController client, ThreadStatusCallback callback) {
		this.udpPortNr = localPort;
        this.client = client;
        this.callBackToController = callback;
	}

	/**
	 * Creates a listener on a socket that is already bound. Tests use this to
	 * listen on an ephemeral loopback port; the application binds the configured
	 * port itself through the public constructor.
	 *
	 * @param boundSocket bound datagram socket this thread takes ownership of
	 * @param client controller that receives the parsed packets
	 * @param callback thread-status sink
	 */
	ReadUDPbyUCXMessageThread(DatagramSocket boundSocket, ChatController client, ThreadStatusCallback callback) {
		this.socket = boundSocket;
		this.udpPortNr = boundSocket.getLocalPort();
		this.client = client;
		this.callBackToController = callback;
	}

	@Override
	public void interrupt() {
		stopping = true;
		super.interrupt();
		closeSocket();
	}

	private void closeSocket() {
		DatagramSocket current = socket;
		if (current != null) current.close();
	}

	boolean matches(int port, boolean log, boolean radio) {
		return isAlive() && !stopping && udpPortNr == port
				&& Boolean.valueOf(log).equals(logEnabled) && Boolean.valueOf(radio).equals(radioEnabled);
	}

	long receivedCount() { return received; }
	long savedCount() { return saved; }
	long dropCount() { return dropped; }
	int boundPort() {
		DatagramSocket current = socket;
		return current == null || current.isClosed() ? -1 : current.getLocalPort();
	}

	String diagnostics() {
		return "Logger UDP port=" + udpPortNr + " bound=" + boundPort()
				+ " received=" + received + " processed=" + processed + " queue=" + queue.size()
				+ " peak=" + highWater + " overflow=" + dropped + " invalid=" + invalid
				+ " saved=" + saved + " persistenceFailures=" + failed + " restarts=" + restarts
				+ " withLocator=" + withLocator + " withoutLocator=" + withoutLocator
				+ " locatorConflicts=" + locatorConflicts
				+ " lastRxEpochMs=" + lastRx + " lastQsoEpochMs=" + lastQso;
	}

	private void report(String detail, boolean critical) {
		try {
			callBackToController.onThreadStatus(ThreadNickName,
					new ThreadStateMessage(ThreadNickName, !stopping, detail, critical));
		} catch (RuntimeException ex) {
			LOG.log(Level.WARNING, "Logger status callback failed", ex);
		}
	}

	/**
	 * Strips binary logger framing bytes before the XML payload. Some UCXLog packets
	 * contain transport bytes before the XML declaration.
	 *
	 * @param rawPacket raw UDP payload
	 * @return cleaned XML string or trimmed original text
	 */
	private String helper_extractXmlPayload(String rawPacket) {
		if (rawPacket == null) {
			return "";
		}

		int xmlStart = rawPacket.indexOf("<?xml");
		if (xmlStart < 0) {
			xmlStart = rawPacket.indexOf("<contactinfo");
		}
		if (xmlStart < 0) {
			xmlStart = rawPacket.indexOf("<contactreplace");
		}
		if (xmlStart < 0) {
			xmlStart = rawPacket.indexOf("<RadioInfo");
		}

		return xmlStart >= 0
				? rawPacket.substring(xmlStart).trim()
				: rawPacket.trim();
	}

	/**
	 * Reads an optional XML child node.
	 *
	 * @param element parent element
	 * @param tagName tag to read
	 * @return trimmed value or empty string
	 */
	private String helper_getOptionalElementText(Element element, String tagName) {
		if (element == null || tagName == null) {
			return "";
		}

		NodeList nodeList = element.getElementsByTagName(tagName);
		if (nodeList == null || nodeList.getLength() == 0 || nodeList.item(0) == null) {
			return "";
		}

		String textContent = nodeList.item(0).getTextContent();
		return textContent == null ? "" : textContent.trim();
	}

	@Override
	public void run() {
		setName("Logger UDP supervisor");
		Thread receiver = null;
		Thread processor = null;
		int tick = 0;
		try {
			while (!stopping) {
				if (processor == null || !processor.isAlive()) {
					processor = launch("Logger XML processor", this::consume, processor != null);
				}
				if (receiver == null || !receiver.isAlive()) {
					receiver = launch("Logger UDP receiver", this::receive, receiver != null);
				}
				Thread.sleep(1000);
				if (++tick % 10 == 0) {
					long start = busySince;
					if (start != 0 && System.nanoTime() - start > TimeUnit.SECONDS.toNanos(10)) {
						LOG.warning("Logger processing stalled: " + diagnostics());
					} else if (LOG.isLoggable(Level.FINE)) {
						LOG.fine(diagnostics());
					}
				}
			}
		} catch (InterruptedException stopped) {
			// Only the supervisor is interrupted. Never interrupt a SQLite write.
		} finally {
			stopping = true;
			closeSocket();
			awaitEnd(receiver);
			inputClosed = true;
			awaitEnd(processor);
			if (!queue.isEmpty()) consume();
			LOG.info(diagnostics());
			report("terminated", false);
		}
	}

	private Thread launch(String name, Runnable task, boolean retry) {
		if (retry) {
			restarts++;
			LOG.warning("Restarting " + name + " on port " + udpPortNr);
		}
		Thread thread = new Thread(task, name);
		thread.setDaemon(true);
		thread.start();
		return thread;
	}

	static void awaitEnd(Thread thread) {
		boolean interrupted = false;
		while (thread != null && thread.isAlive()) {
			try {
				thread.join();
			} catch (InterruptedException ex) {
				interrupted = true;
			}
		}
		if (interrupted) Thread.currentThread().interrupt();
	}

	private void receive() {
		try (DatagramSocket input = socket == null ? new DatagramSocket(null) : socket) {
			socket = input;
			if (stopping) return;
			input.setReceiveBufferSize(Math.max(BUFFER, input.getReceiveBufferSize()));
			if (!input.isBound()) input.bind(new InetSocketAddress(udpPortNr));
			int actual = input.getReceiveBufferSize();
			ready = true;
			LOG.log(actual < BUFFER ? Level.WARNING : Level.INFO,
					"Logger UDP port={0} SO_RCVBUF={1}", new Object[]{input.getLocalPort(), actual});
			report("Listening on UDP " + input.getLocalPort(), false);
			byte[] bytes = new byte[65535];
			DatagramPacket packet = new DatagramPacket(bytes, bytes.length);
			while (!stopping) {
				packet.setLength(bytes.length);
				input.receive(packet);
				lastRx = System.currentTimeMillis();
				received++;
				if (!queue.offer(Arrays.copyOf(bytes, packet.getLength()))) {
					dropped++;
					if ((dropped & (dropped - 1)) == 0) LOG.warning(diagnostics());
				} else {
					highWater = Math.max(highWater, queue.size());
				}
			}
		} catch (IOException | RuntimeException ex) {
			if (!stopping) {
				LOG.log(Level.WARNING, "Logger UDP unavailable on port " + udpPortNr, ex);
				report("UDP unavailable on port " + udpPortNr + ", retrying", true);
			}
		} finally {
			ready = false;
			socket = null;
		}
	}

	private void consume() {
		while (!inputClosed || !queue.isEmpty()) {
			try {
				byte[] data = queue.poll(100, TimeUnit.MILLISECONDS);
				if (data == null) continue;
				busySince = System.nanoTime();
				collecting = true;
				for (int i = 0; i < BATCH; i++) {
					try {
						processUCXUDPMessage(new String(data, StandardCharsets.UTF_8));
					} catch (RuntimeException ex) {
						packetError(ex);
					}
					processed++;
					if (i + 1 == BATCH || (data = queue.poll()) == null) break;
				}
				flushContacts();
			} catch (InterruptedException ex) {
				return;
			} catch (RuntimeException ex) {
				packetError(ex);
			} finally {
				collecting = false;
				busySince = 0;
			}
		}
	}

	private void packetError(Exception ex) {
		invalid++;
		LOG.log(Level.WARNING, "Logger packet rejected", ex);
		report("packet dropped after error: " + ex, false);
	}

	private void flushContacts() {
		if (pending.isEmpty()) return;
		List<ExternalLoggedQso> contacts = List.copyOf(pending);
		pending.clear();
		boolean committed = false;
		if (contacts.size() > 1) {
			try {
				committed = client.recordLoggerBatch(contacts);
			} catch (RuntimeException ex) {
				LOG.log(Level.WARNING, "Logger batch callback failed, retrying individually", ex);
			}
		}
		StringBuilder backup = new StringBuilder();
		for (ExternalLoggedQso contact : contacts) {
			try {
				ChatMember member = contact.toWorkedChatMember();
				if (committed || client.recordLoggedQso(contact, member)) {
					saved++;
					lastQso = System.currentTimeMillis();
				} else {
					failed++;
				}
				backup.append('\n').append(member);
			} catch (RuntimeException ex) {
				failed++;
				packetError(ex);
			}
		}
		if (!backup.isEmpty()) appendToUdpBackupFile(
				client.getChatPreferences().getLogSynch_storeWorkedCallSignsFileNameUDPMessageBackup(),
				backup.toString());
	}

	public String processUCXUDPMessage(String udpPacketToProcess) {

		String udpMsg = helper_extractXmlPayload(udpPacketToProcess);

		report("received Message\n" + udpMsg, false);

		DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
		try {
			dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
		} catch (ParserConfigurationException e1) {

			e1.printStackTrace();
		}

		try {
			DocumentBuilder db = dbf.newDocumentBuilder();
			Document doc = db.parse(new InputSource(new StringReader(udpMsg)));

			/**
			 * case Log-QSO-Packet in ucxlog / DXLog and compatible
			 * 
			 */
			NodeList list = doc.getElementsByTagName("contactinfo");

			if (list.getLength() == 0) {
				list = doc.getElementsByTagName("contactreplace");
				//DXlog will send contactreplace instead of contactinfo on clicking "broadcast whole logbook"
			}

			if (list.getLength() != 0) {

				/*
				 * QSO and TRX information share the same UDP receiver. The log-sync
				 * preference therefore controls processing, not ownership of the socket.
				 */
				if (!(logEnabled != null ? logEnabled : client.getChatPreferences().isLogsynch_ucxUDPWkdCallListenerEnabled())) {
					return "";
				}

				for (int temp = 0; temp < list.getLength(); temp++) {

					Node node = list.item(temp);

					if (node.getNodeType() == Node.ELEMENT_NODE) {

						Element element = (Element) node;

						String call = helper_getOptionalElementText(element, "call");
						String rawBand = helper_getOptionalElementText(element, "band");
						LoggerLocator grid = LoggerLocator.resolve(tag -> helper_getOptionalElementText(element, tag), call);
						LoggedQsoBand loggedBand = LoggedQsoBand.fromLoggerValue(rawBand);
						ExternalLoggedQso loggedQso = ExternalLoggedQso.create(
								call, loggedBand, grid.value(), "UCXLOG").orElse(null);
						if (loggedQso == null) {
							invalid++;
							continue;
						}

						// Count accepted contacts once, irrespective of database retries.
						if (grid.hasConflict()) locatorConflicts++;
						if (loggedQso.getLocator() == null) withoutLocator++;
						else withLocator++;
						pending.add(loggedQso);
						if (!collecting || pending.size() >= BATCH) flushContacts();

					}
				}
			} else {
				flushContacts();
				list = doc.getElementsByTagName("RadioInfo");

				/*
				 * RadioInfo packets may arrive on the shared UDP port even when automatic
				 * QRG synchronization is disabled. Ignore them unless TRX sync is enabled.
				 */
				if (list.getLength() != 0
						&& !(radioEnabled != null ? radioEnabled : client.getChatPreferences().isTrxSynch_ucxLogUDPListenerEnabled())) {
					return "";
				}

				for (int temp = 0; temp < list.getLength(); temp++) {

					Node node = list.item(temp);

					if (node.getNodeType() == Node.ELEMENT_NODE) {

						String formattedQRG;

						Element element = (Element) node;

						Node freqNode = element.getElementsByTagName("Freq").item(0);
						Node modeNode = element.getElementsByTagName("Mode").item(0);
						if (freqNode == null || modeNode == null) {
							System.out.println("[ReadUDPFromUCX, warning]: RadioInfo without Freq or Mode ignored");
							continue;
						}

						Node radioNrNode = element.getElementsByTagName("RadioNr").item(0);
						String radioNr = radioNrNode == null ? null : radioNrNode.getTextContent();
						java.util.Optional<RadioSlot> slot = RadioSlotRouter.forRadioInfo(
								client.getChatPreferences().isTrxSynch_so2rEnabled(), radioNr);
						if (slot.isEmpty()) {
							System.out.println("[ReadUDPFromUCX, warning]: RadioInfo for unknown RadioNr \"" + radioNr + "\" ignored");
							continue;
						}

						String qrg = freqNode.getTextContent();
						qrg = qrg == null ? "" : qrg.trim();
						String mode = modeNode.getTextContent();
						final long frequencyHz;
						try {
							frequencyHz = Math.multiplyExact(Long.parseLong(qrg), 10L);
						} catch (NumberFormatException | ArithmeticException invalidFrequency) {
							System.out.println("[ReadUDPFromUCX, warning]: RadioInfo with invalid Freq ignored");
							continue;
						}
						if (frequencyHz <= 0L) {
							System.out.println("[ReadUDPFromUCX, warning]: RadioInfo with non-positive Freq ignored");
							continue;
						}

//						System.out.println("QRG Length: " + qrg.length() + " // " + qrg);

						/**
						 * The following if statement is only for formatting the frequency input for
						 * good readability to avoid values like 129601000 and set it to something
						 * readable like 1296.010.00
						 * 
						 */
						if (qrg.length() == 6) {
							// 701000 KHz
							formattedQRG = qrg.format("%s.%s.%s", qrg.substring(0, 1), qrg.substring(2, 5),
									qrg.substring(5, 6));

						} else if (qrg.length() == 7) {
							// 700000 KHz
							formattedQRG = qrg.format("%s.%s.%s", qrg.substring(0, 2), qrg.substring(2, 5),
									qrg.substring(5, 7));
						} else if (qrg.length() == 8) {
							// 144.123.22 KHz
							formattedQRG = qrg.format("%s.%s.%s", qrg.substring(0, 3), qrg.substring(3, 6),
									qrg.substring(6, 8));
						} else if (qrg.length() == 9) {
							// 1296.010.00
							formattedQRG = qrg.format("%s.%s.%s", qrg.substring(0, 4), qrg.substring(4, 7),
									qrg.substring(7, 9));
						} else if (qrg.length() == 10) {
							// 10000.010.00
							formattedQRG = qrg.format("%s.%s.%s", qrg.substring(0, 5), qrg.substring(5, 8),
									qrg.substring(8, 10));
						}

						else {
							formattedQRG = qrg;
						}

//						System.out.println("Current Element :" + node.getNodeName());
//						System.out.println("Radio QRG : " + qrg);
//						System.out.println("Radio Mode: " + mode);
//						System.out.println("[ReadUDPFromUCX, Info:] Setted QRG pref to: \"" + qrg + "\"" );

//						this.client.getChatPreferences().getMYQRGFirstCat().set(formattedQRG);

						final String finalFormattedQRG = formattedQRG;
						final RadioSlot target = slot.get();
						helper_runOnFxThread(() ->
								this.client.applyExternalQrg(target, finalFormattedQRG, frequencyHz)
						);

//						System.out.println("[ReadUDPbyUCXTh: ] Radioinfo processed: " + formattedQRG);
					}
				}

			}

		} catch (ParserConfigurationException | SAXException | IOException e) {
			packetError(e);

		}

//		System.out.println("[ReadUDPbyUCXTh: ] worked size = " + this.client.getMap_ucxLogInfoWorkedCalls().size());
//		System.out.println("[ReadUDPbyUCXTh: ] worked size = removeThisActions" );

		return "";
	}

	/**
	 * Appends one line to the UDP backup file. The backup is a convenience copy:
	 * the QSO has already been applied and stored when this runs, so a missing,
	 * empty or unwritable path is logged and the write is skipped.
	 *
	 * @param backupFilePath configured backup file path, may be null or blank
	 * @param text text to append
	 */
	private void appendToUdpBackupFile(String backupFilePath, String text) {
		if (backupFilePath == null || backupFilePath.isBlank()) {
			System.out.println("[ReadUDPFromUCX, warning]: no UDP backup file configured, backup write skipped");
			return;
		}

		try (BufferedWriter backupWriter = new BufferedWriter(new FileWriter(new File(backupFilePath), true))) {
			backupWriter.write(text);
		} catch (IOException exception) {
			System.out.println("[ReadUDPFromUCX, warning]: cannot write UDP backup file \""
					+ backupFilePath + "\": " + exception.getMessage());
		}
	}

	public boolean terminateConnection() throws IOException {
		interrupt();
		return true;

	}

	/**
	 * Runs UI-bound changes on the JavaFX application thread.
	 *
	 * <p>UCXLog UDP packets are processed in a background thread. Some preference
	 * properties are bound to JavaFX controls, so setting them directly from this
	 * thread can crash JavaFX with "Not on FX application thread".</p>
	 *
	 * @param runnable UI-bound update
	 */
	private void helper_runOnFxThread(Runnable runnable) {
		if (runnable == null) {
			return;
		}

		if (client.uiDispatcher().isUiThread()) {
			runnable.run();
		} else {
			client.uiDispatcher().runOnUi(runnable);
		}
	}

}
