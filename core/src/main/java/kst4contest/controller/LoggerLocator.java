package kst4contest.controller;

import java.util.function.Function;
import java.util.regex.Pattern;

/** Resolves the other station's locator from one contactinfo or contactreplace element. */
final class LoggerLocator {
	private static final Pattern SERIAL = Pattern.compile("[0-9]{1,6}");
	private static final Pattern REPORT = Pattern.compile("[0-9]{2,3}");
	private static final Pattern SPACE = Pattern.compile("\\s+");
	private static final Pattern DXLOG = Pattern.compile("(?i)DXLog(?:\\.net)?(?:\\s+.*)?");

	private String locator;
	private boolean conflict;

	private LoggerLocator() {}

	String value() {
		return conflict ? null : locator;
	}

	boolean hasConflict() {
		return conflict;
	}

	private void consider(String candidate) {
		if (candidate == null) return;
		if (locator == null) locator = candidate;
		else if (!locator.equals(candidate)) conflict = true;
	}

	static LoggerLocator resolve(Function<String, String> field, String call) {
		LoggerLocator result = new LoggerLocator();
		// Preserve the existing UCXLog exchange syntax, including 001JO41HK.
		result.consider(WorkedGrossFieldCache.extractLocator6(field.apply("gridsquare")));
		result.consider(WorkedGrossFieldCache.extractLocator6(field.apply("rcvnr")));

		String app = field.apply("app");
		boolean dxLog = DXLOG.matcher(field.apply("logger")).matches() || DXLOG.matcher(app).matches();
		if (dxLog) {
			for (int index = 1; index <= 4; index++) {
				result.consider(wholeLocator(field.apply("exch" + index)));
			}
		}

		// DXLog's N1MM-compatible format identifies itself as N1MM.
		if (dxLog || "N1MM".equalsIgnoreCase(app)) {
			result.consider(receivedGrid(field.apply("CabrilloString"), field.apply("mycall"), call));
		}
		return result;
	}

	private static String wholeLocator(String text) {
		return text.length() == 6 ? WorkedGrossFieldCache.extractLocator6(text) : null;
	}

	private static String receivedGrid(String line, String myCall, String call) {
		// One VHF record: QSO: band mode date time ownCall rst nr ownGrid dxCall rst nr dxGrid.
		// Never scan arbitrary Cabrillo text. A truncated row may contain only our own grid.
		if (line.isEmpty() || line.indexOf('\n') >= 0 || line.indexOf('\r') >= 0) return null;
		String[] parts = SPACE.split(line, 14);
		if (parts.length != 13 || !"QSO:".equalsIgnoreCase(parts[0])
				|| !parts[5].equalsIgnoreCase(myCall) || !parts[9].equalsIgnoreCase(call)
				|| myCall.equalsIgnoreCase(call) || wholeLocator(parts[8]) == null
				|| !REPORT.matcher(parts[6]).matches() || !REPORT.matcher(parts[10]).matches()
				|| !SERIAL.matcher(parts[7]).matches() || !SERIAL.matcher(parts[11]).matches()) {
			return null;
		}
		return wholeLocator(parts[12]);
	}
}
