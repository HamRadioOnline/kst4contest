package kst4contest.controller;

import java.util.OptionalDouble;

import kst4contest.model.ChatPreferences;

/**
 * Fills the configurable text of the automatic QRG reply.
 *
 * <p>Besides the global message variables it knows two of its own, because neither has a
 * global counterpart: {@code REPLYQRG} is the QRG of the chat category the request came
 * from ({@code MYQRG} always means the primary category), and {@code REPLYQTF} is the
 * antenna heading of that radio with its label. {@code REPLYQTF} disappears while no
 * rotator reports a position: {@code MYQTF} would then be only the configured default.</p>
 */
final class QrgAnswerTemplate {

	static final String CATEGORY_QRG = "REPLYQRG";
	static final String CATEGORY_HEADING = "REPLYQTF";

	private QrgAnswerTemplate() {
	}

	/**
	 * @param template configured text
	 * @param categoryQrg QRG of the category the request came from
	 * @param heading reported heading of that radio's rotator, empty when unknown
	 * @param preferences source of the global variables
	 * @return the text to send, or {@code null} when the text is empty or a QRG it needs is missing
	 */
	static String resolve(
			String template,
			String categoryQrg,
			OptionalDouble heading,
			ChatPreferences preferences
	) {
		if (isBlank(template) || isBlank(categoryQrg)) {
			return null;
		}
		if (template.contains("MYQRG") && isBlank(preferences.getMYQRGFirstCat().get())
				|| template.contains("SECONDQRG") && isBlank(preferences.getMYQRGSecondCat().get())) {
			return null;
		}

		String text = template
				.replace(CATEGORY_QRG, categoryQrg.trim())
				.replace(CATEGORY_HEADING, formatHeading(heading));
		text = new MessageVariableResolver(preferences).resolveGlobalVariables(text);
		// An omitted heading leaves its surrounding spaces behind.
		text = text.replaceAll(" {2,}", " ").trim();
		return text.isEmpty() ? null : text;
	}

	private static String formatHeading(OptionalDouble heading) {
		return heading != null && heading.isPresent() && Double.isFinite(heading.getAsDouble())
				? "QTF " + Math.round(heading.getAsDouble()) % 360
				: "";
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}
}
